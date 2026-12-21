package com.benjsicam.blog.gateway.expand;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.comment.CommentEdge;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceBlockingStub;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.post.PostEdge;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceBlockingStub;
import com.benjsicam.blog.proto.user.User;
import com.benjsicam.blog.proto.user.UserEdge;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Looks up records by id, each id once, with one findMany call ({@code id in [...]}) per {@value
 * #MAX_IDS_PER_CALL} ids, which the services answer from their caches. Nothing is kept between
 * calls, so a record is never served as it was before a change.
 */
@Component
public class RecordLookups {

    /**
     * The most ids one call to a microservice looks up: a page of a list is at most 100 records
     * long.
     */
    public static final int MAX_IDS_PER_CALL = 100;

    private final UsersServiceBlockingStub users;
    private final PostsServiceBlockingStub posts;
    private final CommentsServiceBlockingStub comments;

    public RecordLookups(
            UsersServiceBlockingStub users,
            PostsServiceBlockingStub posts,
            CommentsServiceBlockingStub comments) {
        this.users = users;
        this.posts = posts;
        this.comments = comments;
    }

    /** The users with these ids that exist. */
    public Map<String, User> existingUsers(Collection<String> ids) {
        return findExisting(
                ids,
                query ->
                        users.findMany(query).getEdgesList().stream()
                                .map(UserEdge::getNode)
                                .toList(),
                User::getId);
    }

    /** The posts with these ids that exist. */
    public Map<String, Post> existingPosts(Collection<String> ids) {
        return findExisting(
                ids,
                query ->
                        posts.findMany(query).getEdgesList().stream()
                                .map(PostEdge::getNode)
                                .toList(),
                Post::getId);
    }

    /** The comments with these ids that exist. */
    public Map<String, Comment> existingComments(Collection<String> ids) {
        return findExisting(
                ids,
                query ->
                        comments.findMany(query).getEdgesList().stream()
                                .map(CommentEdge::getNode)
                                .toList(),
                Comment::getId);
    }

    /**
     * The users with these ids, or NOT_FOUND, as findUnique would answer, if any of them does not
     * exist.
     */
    public Map<String, User> users(Collection<String> ids) {
        return requireAll(ids, existingUsers(ids));
    }

    /** The posts with these ids, or NOT_FOUND if any of them does not exist. */
    public Map<String, Post> posts(Collection<String> ids) {
        return requireAll(ids, existingPosts(ids));
    }

    static <T> Map<String, T> findExisting(
            Collection<String> ids, Function<Query, List<T>> findMany, Function<T, String> idOf) {
        List<String> unique = new ArrayList<>(new LinkedHashSet<>(ids));
        Map<String, T> found = new HashMap<>();
        for (int start = 0; start < unique.size(); start += MAX_IDS_PER_CALL) {
            List<String> batch =
                    unique.subList(start, Math.min(start + MAX_IDS_PER_CALL, unique.size()));
            Query query =
                    Query.newBuilder()
                            .setWhere(Json.write(Map.of("id", Map.of("in", batch))))
                            .setTake(batch.size())
                            .build();
            for (T record : findMany.apply(query)) {
                found.put(idOf.apply(record), record);
            }
        }
        return found;
    }

    private static <T> Map<String, T> requireAll(Collection<String> ids, Map<String, T> found) {
        if (!found.keySet().containsAll(ids)) {
            throw ApiError.notFound();
        }
        return found;
    }
}
