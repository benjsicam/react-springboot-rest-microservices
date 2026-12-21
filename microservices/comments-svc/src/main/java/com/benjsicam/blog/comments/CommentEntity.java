package com.benjsicam.blog.comments;

import com.benjsicam.blog.data.jpa.RecordEntity;
import com.benjsicam.blog.data.query.EntityFields;
import com.benjsicam.blog.data.query.FieldType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * A comment on a post. It records whether its post is a draft, and who wrote the post: the comments
 * of a draft are its author's alone to read. The gateway keeps them in step (see
 * setPostVisibility), which neither versions nor dates the change, since the comment itself does
 * not change.
 */
@Entity
@Table(name = "comments")
public class CommentEntity extends RecordEntity {

    /** The fields that queries may filter, sort and select on. */
    public static final EntityFields FIELDS =
            EntityFields.builder()
                    .field("text", FieldType.STRING)
                    .field("author", FieldType.UUID)
                    .field("post", FieldType.UUID)
                    .field("postDraft", FieldType.BOOLEAN)
                    .field("postAuthor", FieldType.UUID)
                    .field("createdAt", FieldType.DATE_TIME)
                    .field("updatedAt", FieldType.DATE_TIME)
                    .field("version", FieldType.INT)
                    .build();

    private String text;

    /** The id of the user who wrote the comment. */
    private UUID author;

    /** The id of the post the comment is on. */
    private UUID post;

    @Column(nullable = false)
    private boolean postDraft;

    /** The id of the user who wrote the post, who may read its comments while it is a draft. */
    private UUID postAuthor;

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public UUID getAuthor() {
        return author;
    }

    public void setAuthor(UUID author) {
        this.author = author;
    }

    public UUID getPost() {
        return post;
    }

    public void setPost(UUID post) {
        this.post = post;
    }

    public boolean isPostDraft() {
        return postDraft;
    }

    public void setPostDraft(boolean postDraft) {
        this.postDraft = postDraft;
    }

    public UUID getPostAuthor() {
        return postAuthor;
    }

    public void setPostAuthor(UUID postAuthor) {
        this.postAuthor = postAuthor;
    }
}
