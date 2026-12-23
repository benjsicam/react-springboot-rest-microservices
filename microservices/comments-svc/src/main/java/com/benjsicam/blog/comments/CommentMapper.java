package com.benjsicam.blog.comments;

import com.benjsicam.blog.data.jpa.Timestamps;
import com.benjsicam.blog.proto.comment.Comment;
import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import java.util.Set;

/** Comments as the service answers with them, and as the search index keeps them. */
public final class CommentMapper {

    private CommentMapper() {}

    public static Comment toMessage(CommentEntity comment, Set<String> select) {
        Comment.Builder message =
                Comment.newBuilder()
                        .setId(comment.getId().toString())
                        .setCreatedAt(Timestamps.format(comment.getCreatedAt()))
                        .setUpdatedAt(Timestamps.format(comment.getUpdatedAt()))
                        .setVersion(comment.getVersion())
                        .setPostDraft(comment.isPostDraft());
        if (comment.getText() != null) {
            message.setText(comment.getText());
        }
        if (comment.getAuthor() != null) {
            message.setAuthor(comment.getAuthor().toString());
        }
        if (comment.getPost() != null) {
            message.setPost(comment.getPost().toString());
        }
        if (comment.getPostAuthor() != null) {
            message.setPostAuthor(comment.getPostAuthor().toString());
        }
        return message.build();
    }

    /** A comment of a draft is a draft too, which only the post's author finds. */
    public static SearchDocument toDocument(CommentEntity comment) {
        SearchDocument.Builder document =
                SearchDocument.newBuilder()
                        .setType(RecordType.RECORD_TYPE_COMMENT)
                        .setId(comment.getId().toString())
                        .setCreatedAt(Timestamps.format(comment.getCreatedAt()))
                        .setDraft(comment.isPostDraft());
        if (comment.getAuthor() != null) {
            document.setAuthor(comment.getAuthor().toString());
        }
        if (comment.getPost() != null) {
            document.setPost(comment.getPost().toString());
        }
        if (comment.getPostAuthor() != null) {
            document.setOwner(comment.getPostAuthor().toString());
        }
        if (comment.getText() != null) {
            document.setText(comment.getText());
        }
        return document.build();
    }
}
