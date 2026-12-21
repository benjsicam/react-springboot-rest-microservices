package com.benjsicam.blog.gateway.comments;

import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.comment.Comment;
import tools.jackson.databind.node.ObjectNode;

/**
 * The comments of a draft are its author's alone to read, as the draft is. Each comment records whether its post is a
 * draft and who wrote it (see comments-svc's setPostVisibility), so that every list, count and lookup can filter on
 * it.
 */
public final class CommentAccess {

    private CommentAccess() {}

    /**
     * The filter of the comments someone may read (in comments-svc's field names): those of published posts, and
     * those of their own drafts.
     */
    public static ObjectNode visibleTo(UserDto viewer) {
        ObjectNode published = Json.object().put("postDraft", false);
        if (viewer == null) {
            return published;
        }
        ObjectNode filter = Json.object();
        filter.putArray("OR").add(published).add(Json.object().put("postAuthor", viewer.id()));
        return filter;
    }

    /** Whether someone may read a comment. */
    public static boolean isVisibleTo(Comment comment, UserDto viewer) {
        return !comment.getPostDraft()
                || (viewer != null && viewer.id().equals(comment.getPostAuthor()));
    }
}
