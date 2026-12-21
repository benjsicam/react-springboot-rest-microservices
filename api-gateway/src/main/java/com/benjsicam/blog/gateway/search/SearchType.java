package com.benjsicam.blog.gateway.search;

import com.benjsicam.blog.gateway.http.ApiEnum;
import com.benjsicam.blog.proto.search.RecordType;
import io.swagger.v3.oas.annotations.media.Schema;

/** A kind of record the search finds. */
@Schema(name = "SearchType", enumAsRef = true)
public enum SearchType implements ApiEnum {
    POST("post", RecordType.RECORD_TYPE_POST),
    COMMENT("comment", RecordType.RECORD_TYPE_COMMENT),
    USER("user", RecordType.RECORD_TYPE_USER);

    private final String value;
    private final RecordType recordType;

    SearchType(String value, RecordType recordType) {
        this.value = value;
        this.recordType = recordType;
    }

    @Override
    public String value() {
        return value;
    }

    /** The type as search-svc names it. */
    public RecordType recordType() {
        return recordType;
    }
}
