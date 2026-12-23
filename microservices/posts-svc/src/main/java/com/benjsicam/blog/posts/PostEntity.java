package com.benjsicam.blog.posts;

import com.benjsicam.blog.data.jpa.RecordEntity;
import com.benjsicam.blog.data.query.EntityFields;
import com.benjsicam.blog.data.query.FieldType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

/** A post: a draft until it is published, which only its author may read. */
@Entity
@Table(name = "posts")
public class PostEntity extends RecordEntity {

    /** The fields that queries may filter, sort and select on. */
    public static final EntityFields FIELDS =
            EntityFields.builder()
                    .field("title", FieldType.STRING)
                    .field("body", FieldType.STRING)
                    .field("published", FieldType.BOOLEAN)
                    .field("author", FieldType.UUID)
                    .field("createdAt", FieldType.DATE_TIME)
                    .field("updatedAt", FieldType.DATE_TIME)
                    .field("version", FieldType.INT)
                    .build();

    @Column(nullable = false)
    private String title;

    private String body;

    private Boolean published;

    /** The id of the user who wrote the post. */
    private UUID author;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public Boolean getPublished() {
        return published;
    }

    public void setPublished(Boolean published) {
        this.published = published;
    }

    public UUID getAuthor() {
        return author;
    }

    public void setAuthor(UUID author) {
        this.author = author;
    }
}
