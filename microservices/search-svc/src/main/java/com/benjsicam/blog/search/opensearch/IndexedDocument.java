package com.benjsicam.blog.search.opensearch;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchDocument;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A record as the search index keeps it (see search/index.json): never a user's email.
 *
 * @param type the record's type: post, comment or user
 * @param key the document's id, unique across types, which breaks ties in the order of hits
 * @param owner who may find the record while it is a draft (a post, or a comment on one): its
 *     post's author
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IndexedDocument(
        String type,
        String id,
        String key,
        String author,
        String post,
        String owner,
        boolean draft,
        String createdAt,
        String title,
        String body,
        String text,
        String name) {

    /**
     * The highlighter wraps each match in these: characters of Unicode's private use area, which
     * are taken out of every text that is indexed (see {@link #from}), so that the parts of a
     * highlight are told apart without HTML, which a client would have to escape, and so that a
     * record's own text cannot fake a match. Not control characters: the unified highlighter trims
     * those (as whitespace) off both ends of a fragment, and with them the tag of a match that
     * starts or ends it.
     */
    public static final String HIGHLIGHT_PRE_TAG = "\uE000";

    public static final String HIGHLIGHT_POST_TAG = "\uE001";

    /** The name of a record type in the index and in cursors, or null for none. */
    public static String typeName(RecordType type) {
        return switch (type) {
            case RECORD_TYPE_POST -> "post";
            case RECORD_TYPE_COMMENT -> "comment";
            case RECORD_TYPE_USER -> "user";
            default -> null;
        };
    }

    /** The record type of a name in the index. */
    public static RecordType recordType(String name) {
        return switch (name) {
            case "post" -> RecordType.RECORD_TYPE_POST;
            case "comment" -> RecordType.RECORD_TYPE_COMMENT;
            case "user" -> RecordType.RECORD_TYPE_USER;
            default -> RecordType.RECORD_TYPE_UNSPECIFIED;
        };
    }

    /** The id of a record's document: ids are unique per type only. */
    public static String documentId(RecordType type, String id) {
        return typeName(type) + ":" + id;
    }

    /** The document of a record that a search feed sent. */
    public static IndexedDocument from(SearchDocument source) {
        return new IndexedDocument(
                typeName(source.getType()),
                source.getId(),
                documentId(source.getType(), source.getId()),
                orNull(source.getAuthor()),
                orNull(source.getPost()),
                orNull(source.getOwner()),
                source.getDraft(),
                orNull(source.getCreatedAt()),
                clean(source.getTitle()),
                clean(source.getBody()),
                clean(source.getText()),
                clean(source.getName()));
    }

    private static String orNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static String clean(String text) {
        return orNull(text.replace(HIGHLIGHT_PRE_TAG, " ").replace(HIGHLIGHT_POST_TAG, " "));
    }
}
