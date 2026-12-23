package com.benjsicam.blog.gateway.users;

import com.benjsicam.blog.proto.user.User;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/** A user as anyone sees them: an email is shown to its owner only, on GET /me. */
@Schema(name = "PublicUser")
public record PublicUserDto(
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String id,
        @Schema(requiredMode = RequiredMode.REQUIRED) String name,
        @Schema(minimum = "0", nullable = true) Integer age,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String createdAt,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String updatedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) int version) {

    public static PublicUserDto from(User user) {
        return UserDto.from(user).toPublic();
    }
}
