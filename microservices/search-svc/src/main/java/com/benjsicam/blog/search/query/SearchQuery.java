package com.benjsicam.blog.search.query;

import static com.benjsicam.blog.search.ErrorMessages.invalidArgument;

import com.benjsicam.blog.proto.search.RecordType;
import com.benjsicam.blog.proto.search.SearchInput;
import com.benjsicam.blog.proto.search.SearchSort;
import com.benjsicam.blog.search.ErrorMessages;
import com.benjsicam.blog.search.opensearch.IndexedDocument;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.opensearch.client.opensearch._types.FieldValue;

/**
 * A search, checked.
 *
 * @param text what to look for, trimmed
 * @param types the names of the record types to find (see {@link IndexedDocument#typeName}): any
 *     when empty
 * @param author only the records of this user, when set
 * @param from only the records created at or after this time, when set
 * @param to only the records created before this time, when set
 * @param size the page size
 * @param after the sort values of the last hit of the previous page (see {@link SearchCursors}),
 *     when set
 * @param viewer the user who searches, who finds their own drafts too, when signed in
 */
public record SearchQuery(
        String text,
        List<String> types,
        String author,
        Instant from,
        Instant to,
        Sort sort,
        int size,
        List<FieldValue> after,
        String viewer) {

    /** The limits of a search, the same in every implementation of the blog. */
    public static final int MAX_QUERY_LENGTH = 200;

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;

    private static final Pattern UUID =
            Pattern.compile(
                    "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern RFC_3339 =
            Pattern.compile(
                    "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})$",
                    Pattern.CASE_INSENSITIVE);

    /** The order of the hits: the best matches first, or the newest records first. */
    public enum Sort {
        RELEVANCE("relevance"),
        NEWEST("newest");

        private final String cursorName;

        Sort(String cursorName) {
            this.cursorName = cursorName;
        }

        /** Its name in cursors. */
        public String cursorName() {
            return cursorName;
        }
    }

    /** Checks a search: INVALID_ARGUMENT, with a message for the user, when it is not one. */
    public static SearchQuery parse(SearchInput input) {
        String text = input.getQuery().strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > MAX_QUERY_LENGTH) {
            throw invalidArgument(ErrorMessages.INVALID_QUERY);
        }

        List<String> types = new ArrayList<>();
        for (RecordType type : input.getTypesList()) {
            String name = IndexedDocument.typeName(type);
            if (name == null) {
                throw invalidArgument(ErrorMessages.INVALID_TYPE);
            }
            types.add(name);
        }

        String author = emptyToNull(input.getAuthor());
        if (author != null && !UUID.matcher(author).matches()) {
            throw invalidArgument(ErrorMessages.INVALID_AUTHOR);
        }

        Instant from = parseTime(input.getFrom());
        Instant to = parseTime(input.getTo());
        if (from != null && to != null && !from.isBefore(to)) {
            throw invalidArgument(ErrorMessages.INVALID_RANGE);
        }

        int size = input.getFirst() == 0 ? DEFAULT_PAGE_SIZE : input.getFirst();
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw invalidArgument(ErrorMessages.INVALID_PAGE_SIZE);
        }

        Sort sort = input.getSort() == SearchSort.SEARCH_SORT_NEWEST ? Sort.NEWEST : Sort.RELEVANCE;
        List<FieldValue> after =
                input.getAfter().isEmpty() ? null : SearchCursors.decode(input.getAfter(), sort);

        return new SearchQuery(
                text,
                List.copyOf(types),
                author,
                from,
                to,
                sort,
                size,
                after,
                emptyToNull(input.getViewer()));
    }

    private static Instant parseTime(String value) {
        if (value.isEmpty()) {
            return null;
        }
        if (!RFC_3339.matcher(value).matches()) {
            throw invalidArgument(ErrorMessages.INVALID_DATE);
        }
        try {
            return OffsetDateTime.parse(value.toUpperCase(Locale.ROOT)).toInstant();
        } catch (DateTimeParseException error) {
            throw invalidArgument(ErrorMessages.INVALID_DATE);
        }
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
