package com.benjsicam.blog.gateway.users;

import com.benjsicam.blog.gateway.auth.AuthRequests;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.Set;

/** The bodies of the endpoints of the signed-in user's account. */
public final class MeRequests {

    private MeRequests() {}

    /**
     * A change of the profile: the fields it sets, a {@code null} age clearing it. A class rather than a record, so
     * that it tells a field set to {@code null} from a field left out.
     */
    @Schema(name = "UpdateProfileInput")
    public static class UpdateProfileRequest {

        @Schema(maxLength = AuthRequests.NAME_MAX_LENGTH)
        @Size(min = 1, max = AuthRequests.NAME_MAX_LENGTH)
        private String name;

        @Schema(minimum = "0", maximum = "150", nullable = true, description = "null for none")
        @Min(0)
        @Max(AuthRequests.AGE_MAX)
        private Integer age;

        @JsonIgnore
        private final Set<String> fields = new LinkedHashSet<>();

        public String getName() {
            return name;
        }

        @JsonSetter("name")
        public void setName(String name) {
            // A null name changes nothing: an account always has one
            if (name != null) {
                this.name = name;
                fields.add("name");
            }
        }

        public Integer getAge() {
            return age;
        }

        @JsonSetter("age")
        public void setAge(Integer age) {
            this.age = age;
            fields.add("age");
        }

        /** The fields the request sets, in order. */
        public Set<String> fields() {
            return fields;
        }
    }

    @Schema(name = "UpdateEmailInput")
    public record UpdateEmailRequest(
            @Schema(format = "email", maxLength = AuthRequests.EMAIL_MAX_LENGTH, requiredMode = RequiredMode.REQUIRED)
                    @NotNull
                    @Email
                    @Size(max = AuthRequests.EMAIL_MAX_LENGTH)
                    String email,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull String currentPassword) {}

    @Schema(name = "UpdatePasswordInput")
    public record UpdatePasswordRequest(
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull String currentPassword,
            @Schema(
                            minLength = 8,
                            maxLength = AuthRequests.PASSWORD_MAX_LENGTH,
                            description = "8 characters to 72 bytes",
                            requiredMode = RequiredMode.REQUIRED)
                    @NotNull
                    @Size(max = AuthRequests.PASSWORD_MAX_LENGTH)
                    String newPassword,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull String confirmPassword) {}
}
