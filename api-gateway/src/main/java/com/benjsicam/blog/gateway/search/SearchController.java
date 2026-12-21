package com.benjsicam.blog.gateway.search;

import com.benjsicam.blog.gateway.auth.RateLimit;
import com.benjsicam.blog.gateway.auth.RateLimiter;
import com.benjsicam.blog.gateway.comments.CommentAccess;
import com.benjsicam.blog.gateway.comments.CommentDto;
import com.benjsicam.blog.gateway.expand.RecordLookups;
import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ClientAddresses;
import com.benjsicam.blog.gateway.http.ErrorCode;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.openapi.ApiErrors;
import com.benjsicam.blog.gateway.openapi.SignedIn;
import com.benjsicam.blog.gateway.posts.PostAccess;
import com.benjsicam.blog.gateway.posts.PostDto;
import com.benjsicam.blog.gateway.query.PageInfoDto;
import com.benjsicam.blog.gateway.search.SearchResultDto.HighlightDto;
import com.benjsicam.blog.gateway.users.PublicUserDto;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.search.SearchHit;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchPayload;
import com.benjsicam.blog.proto.search.SearchServiceGrpc.SearchServiceBlockingStub;
import com.benjsicam.blog.proto.user.User;
import io.grpc.Status;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Full-text search over posts, comments and users, through search-svc and its OpenSearch index. */
@RestController
@Tag(name = "search")
public class SearchController {

    private static final Logger log = LoggerFactory.getLogger(SearchController.class);

    private final SearchServiceBlockingStub search;
    private final RecordLookups lookups;
    private final RateLimiter rateLimiter;

    public SearchController(
            SearchServiceBlockingStub search, RecordLookups lookups, RateLimiter rateLimiter) {
        this.search = search;
        this.lookups = lookups;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/search")
    @Operation(
            summary = "Search posts, comments and users",
            description =
                    "The most relevant first (or the newest), with the text around each match. Users are found"
                            + " by name. Drafts, and the comments on them, are found by their author only. Changes are found"
                            + " within a few seconds.")
    @SignedIn(optional = true)
    @ApiErrors({400, 401, 429, 503})
    public SearchPage search(
            HttpServletRequest request,
            @AuthenticationPrincipal UserDto viewer,
            @Valid @ParameterObject SearchParams params) {
        rateLimiter.consume(RateLimit.SEARCH_PER_IP.hit(ClientAddresses.of(request)));

        SearchPayload payload = search(inputOf(params, viewer));
        List<SearchHit> hits = payload.getHitsList();
        List<SearchResultDto> data = results(hits, viewer);

        // The cursors are those of the hits searched, shown or not, so that the next page starts
        // after them
        PageInfoDto pageInfo =
                new PageInfoDto(
                        hits.isEmpty() ? "" : hits.getFirst().getCursor(),
                        hits.isEmpty() ? "" : hits.getLast().getCursor(),
                        payload.getHasNextPage(),
                        params.after() != null && !params.after().isEmpty());
        // The hits left out are not counted either, so that a search whose records fit on one page
        // counts what it
        // shows, and a record the viewer may not see adds nothing to the count
        long totalCount = Math.max(0, payload.getTotalCount() - (hits.size() - data.size()));
        return new SearchPage(data, pageInfo, totalCount);
    }

    private SearchPayload search(SearchInput input) {
        try {
            return search.search(input);
        } catch (RuntimeException e) {
            // Only search fails while OpenSearch or search-svc is down: the rest of the API does
            // not need them
            if (GrpcErrors.hasCode(e, Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED)) {
                log.atWarn().setCause(e).log("Search is unavailable");
                throw new ApiError(ErrorCode.SERVICE_UNAVAILABLE, ErrorMessages.SEARCH_UNAVAILABLE);
            }
            throw e;
        }
    }

    private static SearchInput inputOf(SearchParams params, UserDto viewer) {
        SearchInput.Builder input =
                SearchInput.newBuilder()
                        .setQuery(params.q())
                        .setSort(
                                params.sort() == null
                                        ? SearchSortOrder.RELEVANCE.sort()
                                        : params.sort().sort())
                        .setViewer(viewer == null ? "" : viewer.id());
        if (params.type() != null) {
            params.type().forEach(type -> input.addTypes(type.recordType()));
        }
        if (params.author() != null) {
            input.setAuthor(params.author());
        }
        if (params.from() != null) {
            input.setFrom(params.from());
        }
        if (params.to() != null) {
            input.setTo(params.to());
        }
        if (params.first() != null) {
            input.setFirst(params.first());
        }
        if (params.after() != null) {
            input.setAfter(params.after());
        }
        return input.build();
    }

    /**
     * The records of hits, read from their services, with their authors (and a comment's post), in the search's order.
     * The index lags behind the services by a moment: a record deleted since is left out, and so is one that the viewer
     * may no longer read (a post unpublished since).
     */
    private List<SearchResultDto> results(List<SearchHit> hits, UserDto viewer) {
        List<String> postIds = new ArrayList<>();
        List<String> commentIds = new ArrayList<>();
        List<String> userIds = new ArrayList<>();
        for (SearchHit hit : hits) {
            switch (hit.getType()) {
                case RECORD_TYPE_POST -> postIds.add(hit.getId());
                case RECORD_TYPE_COMMENT -> commentIds.add(hit.getId());
                case RECORD_TYPE_USER -> userIds.add(hit.getId());
                default -> {
                    // Logged below, in the search's order
                }
            }
        }
        Map<String, Post> posts = lookups.existingPosts(postIds);
        Map<String, Comment> comments = lookups.existingComments(commentIds);

        // The authors of the posts and comments, the users found, and the posts of the comments
        Set<String> authorIds = new LinkedHashSet<>(userIds);
        posts.values().forEach(post -> authorIds.add(post.getAuthor()));
        comments.values().forEach(comment -> authorIds.add(comment.getAuthor()));
        Map<String, User> users = lookups.existingUsers(authorIds);
        Map<String, Post> commented =
                lookups.existingPosts(
                        comments.values().stream().map(Comment::getPost).distinct().toList());

        List<SearchResultDto> results = new ArrayList<>();
        for (SearchHit hit : hits) {
            SearchResultDto result =
                    switch (hit.getType()) {
                        case RECORD_TYPE_POST ->
                                postResult(hit, posts.get(hit.getId()), users, viewer);
                        case RECORD_TYPE_COMMENT ->
                                commentResult(
                                        hit, comments.get(hit.getId()), users, commented, viewer);
                        case RECORD_TYPE_USER -> userResult(hit, users.get(hit.getId()));
                        default -> {
                            log.atWarn()
                                    .addKeyValue("type", hit.getType())
                                    .log("Search found a record of an unknown type");
                            yield null;
                        }
                    };
            if (result != null) {
                results.add(result);
            }
        }
        return results;
    }

    private static SearchResultDto postResult(
            SearchHit hit, Post post, Map<String, User> users, UserDto viewer) {
        if (post == null || !PostAccess.isVisibleTo(post, viewer)) {
            return null;
        }
        PostDto dto = PostDto.from(post, publicUser(users.get(post.getAuthor())));
        return result(hit, SearchType.POST, dto, null, null);
    }

    private static SearchResultDto commentResult(
            SearchHit hit,
            Comment comment,
            Map<String, User> users,
            Map<String, Post> posts,
            UserDto viewer) {
        if (comment == null || !CommentAccess.isVisibleTo(comment, viewer)) {
            return null;
        }
        Post post = posts.get(comment.getPost());
        PostDto postDto =
                post != null && PostAccess.isVisibleTo(post, viewer) ? PostDto.from(post) : null;
        CommentDto dto =
                CommentDto.from(comment, publicUser(users.get(comment.getAuthor())), postDto);
        return result(hit, SearchType.COMMENT, null, dto, null);
    }

    private static SearchResultDto userResult(SearchHit hit, User user) {
        if (user == null) {
            return null;
        }
        return result(hit, SearchType.USER, null, null, PublicUserDto.from(user));
    }

    private static SearchResultDto result(
            SearchHit hit, SearchType type, PostDto post, CommentDto comment, PublicUserDto user) {
        List<HighlightDto> highlights =
                hit.getHighlightsList().stream().map(HighlightDto::from).toList();
        return new SearchResultDto(
                type, hit.getScore(), hit.getCursor(), highlights, post, comment, user);
    }

    private static PublicUserDto publicUser(User user) {
        return user == null ? null : PublicUserDto.from(user);
    }
}
