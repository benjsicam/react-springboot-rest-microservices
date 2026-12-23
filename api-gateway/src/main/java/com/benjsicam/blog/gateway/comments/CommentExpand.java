package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.http.ApiEnum;
import io.swagger.v3.oas.annotations.media.Schema;

/** The related records a comment can embed. */
@Schema(name = "CommentExpand", enumAsRef = true)
public enum CommentExpand implements ApiEnum {
    AUTHOR("author"),
    POST("post");

    private final String value;

    CommentExpand(String value) {
        this.value = value;
    }

    @Override
    public String value() {
        return value;
    }
}
