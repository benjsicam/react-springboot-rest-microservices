package com.benjsicam.blog.gateway.expand;

import com.benjsicam.blog.gateway.comments.CommentDto;
import com.benjsicam.blog.gateway.comments.CommentExpand;
import com.benjsicam.blog.gateway.posts.PostDto;
import com.benjsicam.blog.gateway.posts.PostExpand;
import com.benjsicam.blog.gateway.users.PublicUserDto;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.user.User;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Embeds the related records that a request asks for ({@code expand}) in the records it answers
 * with. The related records of a whole page are looked up together: the authors of a page of 100
 * posts take one call to the users service, not one per post (the N+1 problem).
 */
@Component
public class RecordExpander {

    private final RecordLookups lookups;

    public RecordExpander(RecordLookups lookups) {
        this.lookups = lookups;
    }

    /** Posts as the API answers them, with the related records of {@code expand}. */
    public List<PostDto> posts(List<Post> records, Collection<PostExpand> expand) {
        boolean withAuthor = expand != null && expand.contains(PostExpand.AUTHOR);
        Map<String, User> authors =
                withAuthor
                        ? lookups.users(records.stream().map(Post::getAuthor).toList())
                        : Map.of();
        List<PostDto> posts = new ArrayList<>();
        for (Post record : records) {
            PublicUserDto author =
                    withAuthor ? PublicUserDto.from(authors.get(record.getAuthor())) : null;
            posts.add(PostDto.from(record, author));
        }
        return posts;
    }

    public PostDto post(Post record, Collection<PostExpand> expand) {
        return posts(List.of(record), expand).get(0);
    }

    /** Comments as the API answers them, with the related records of {@code expand}. */
    public List<CommentDto> comments(List<Comment> records, Collection<CommentExpand> expand) {
        boolean withAuthor = expand != null && expand.contains(CommentExpand.AUTHOR);
        boolean withPost = expand != null && expand.contains(CommentExpand.POST);
        Map<String, User> authors =
                withAuthor
                        ? lookups.users(records.stream().map(Comment::getAuthor).toList())
                        : Map.of();
        Map<String, Post> posts =
                withPost
                        ? lookups.posts(records.stream().map(Comment::getPost).toList())
                        : Map.of();
        List<CommentDto> comments = new ArrayList<>();
        for (Comment record : records) {
            PublicUserDto author =
                    withAuthor ? PublicUserDto.from(authors.get(record.getAuthor())) : null;
            PostDto post = withPost ? PostDto.from(posts.get(record.getPost())) : null;
            comments.add(CommentDto.from(record, author, post));
        }
        return comments;
    }

    public CommentDto comment(Comment record, Collection<CommentExpand> expand) {
        return comments(List.of(record), expand).get(0);
    }
}
