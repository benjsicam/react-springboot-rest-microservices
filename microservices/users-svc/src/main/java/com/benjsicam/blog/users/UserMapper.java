package com.benjsicam.blog.users;

import com.benjsicam.blog.data.jpa.Timestamps;
import com.benjsicam.blog.proto.user.User;
import java.util.Set;

/**
 * Users as the service answers with them: never with the password hash, unless the caller selects
 * it.
 */
public final class UserMapper {

    static final String PASSWORD = "password";

    private UserMapper() {}

    public static User toMessage(UserEntity user, Set<String> select) {
        User.Builder message =
                User.newBuilder()
                        .setId(user.getId().toString())
                        .setCreatedAt(Timestamps.format(user.getCreatedAt()))
                        .setUpdatedAt(Timestamps.format(user.getUpdatedAt()))
                        .setVersion(user.getVersion());
        if (user.getName() != null) {
            message.setName(user.getName());
        }
        if (user.getEmail() != null) {
            message.setEmail(user.getEmail());
        }
        if (user.getAge() != null) {
            message.setAge(user.getAge());
        }
        // Signing in and checking the current password select it,
        // from the database: it is never cached
        if (select.contains(PASSWORD) && user.getPassword() != null) {
            message.setPassword(user.getPassword());
        }
        return message.build();
    }
}
