package com.benjsicam.blog.posts;

import com.benjsicam.blog.data.jpa.Timestamps;
import com.benjsicam.blog.proto.post.Post;
import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import java.util.Set;

/** Posts as the service answers with them, and as the search index keeps them. */
public final class PostMapper {

    private PostMapper() {}

    public static Post toMessage(PostEntity post, Set<String> select) {
        Post.Builder message =
                Post.newBuilder()
                        .setId(post.getId().toString())
                        .setTitle(post.getTitle())
                        .setCreatedAt(Timestamps.format(post.getCreatedAt()))
                        .setUpdatedAt(Timestamps.format(post.getUpdatedAt()))
                        .setVersion(post.getVersion());
        if (post.getBody() != null) {
            message.setBody(post.getBody());
        }
        if (post.getPublished() != null) {
            message.setPublished(post.getPublished());
        }
        if (post.getAuthor() != null) {
            message.setAuthor(post.getAuthor().toString());
        }
        return message.build();
    }

    /** A post that is not published is a draft, which only its author finds. */
    public static SearchDocument toDocument(PostEntity post) {
        SearchDocument.Builder document =
                SearchDocument.newBuilder()
                        .setType(RecordType.RECORD_TYPE_POST)
                        .setId(post.getId().toString())
                        .setCreatedAt(Timestamps.format(post.getCreatedAt()))
                        .setDraft(!Boolean.TRUE.equals(post.getPublished()))
                        .setTitle(post.getTitle());
        if (post.getAuthor() != null) {
            document.setAuthor(post.getAuthor().toString()).setOwner(post.getAuthor().toString());
        }
        if (post.getBody() != null) {
            document.setBody(post.getBody());
        }
        return document.build();
    }
}
