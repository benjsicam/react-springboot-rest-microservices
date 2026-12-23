package com.benjsicam.blog.data.jpa;

import com.benjsicam.blog.data.query.EntityFields;
import com.benjsicam.blog.data.query.FieldType;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

/** A record of every field type, for the tests of the shared query and cache code. */
@Entity
@Table(name = "notes")
public class Note extends RecordEntity {

    public static final EntityFields FIELDS =
            EntityFields.builder()
                    .field("title", FieldType.STRING)
                    .field("body", FieldType.STRING)
                    .field("rank", FieldType.INT)
                    .field("published", FieldType.BOOLEAN)
                    .field("author", FieldType.UUID)
                    .field("createdAt", FieldType.DATE_TIME)
                    .field("updatedAt", FieldType.DATE_TIME)
                    .build();

    private String title;
    private String body;
    private Integer rank;
    private Boolean published;
    private UUID author;

    protected Note() {}

    public Note(String title, String body, Integer rank, Boolean published, UUID author) {
        this.title = title;
        this.body = body;
        this.rank = rank;
        this.published = published;
        this.author = author;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getBody() {
        return body;
    }

    public Integer getRank() {
        return rank;
    }

    public Boolean getPublished() {
        return published;
    }

    public UUID getAuthor() {
        return author;
    }

    @Override
    public String toString() {
        return title;
    }
}
