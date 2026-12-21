package com.benjsicam.blog.gateway.users;

import com.benjsicam.blog.proto.user.User;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/** An account as its owner sees it: with its email. */
@Schema(name = "User")
public record UserDto(
        @Schema(format = "uuid", requiredMode = RequiredMode.REQUIRED) String id,
        @Schema(requiredMode = RequiredMode.REQUIRED) String name,
        @Schema(format = "email", requiredMode = RequiredMode.REQUIRED) String email,
        @Schema(minimum = "0", nullable = true) Integer age,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String createdAt,
        @Schema(format = "date-time", requiredMode = RequiredMode.REQUIRED) String updatedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) int version) {

    /** A user of users-svc, as the API answers it to its owner. */
    public static UserDto from(User user) {
        return new UserDto(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.hasAge() ? user.getAge() : null,
                user.getCreatedAt(),
                user.getUpdatedAt(),
                user.getVersion());
    }

    /** The account as anyone else sees it: without its email. */
    public PublicUserDto toPublic() {
        return new PublicUserDto(id, name, age, createdAt, updatedAt, version);
    }
}
