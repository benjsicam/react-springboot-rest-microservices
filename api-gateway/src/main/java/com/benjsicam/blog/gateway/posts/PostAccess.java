package com.benjsicam.blog.gateway.posts;

import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.post.Post;
import tools.jackson.databind.node.ObjectNode;

/**
 * A draft is its author's alone: every list, count and lookup of posts leaves out the drafts of
 * others.
 */
public final class PostAccess {

    private PostAccess() {}

    /**
     * The filter of the posts someone may read (in posts-svc's field names): the published ones,
     * and their drafts.
     */
    public static ObjectNode visibleTo(UserDto viewer) {
        ObjectNode published = Json.object().put("published", true);
        if (viewer == null) {
            return published;
        }
        ObjectNode filter = Json.object();
        filter.putArray("OR").add(published).add(Json.object().put("author", viewer.id()));
        return filter;
    }

    /** Whether someone may read a post. */
    public static boolean isVisibleTo(Post post, UserDto viewer) {
        return post.getPublished() || (viewer != null && viewer.id().equals(post.getAuthor()));
    }
}
