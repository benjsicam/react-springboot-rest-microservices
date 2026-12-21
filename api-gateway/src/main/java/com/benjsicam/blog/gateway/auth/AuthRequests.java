package com.benjsicam.blog.gateway.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The bodies of the auth endpoints. */
public final class AuthRequests {

    /** The limits of the fields of an account (see the shared rules of the blog). */
    public static final int NAME_MAX_LENGTH = 100;

    public static final int EMAIL_MAX_LENGTH = 254;
    public static final int AGE_MAX = 150;
    public static final int PASSWORD_MAX_LENGTH = 72;

    private AuthRequests() {}

    @Schema(name = "SignupInput")
    public record SignupRequest(
            @Schema(maxLength = NAME_MAX_LENGTH, requiredMode = RequiredMode.REQUIRED)
                    @NotEmpty
                    @Size(max = NAME_MAX_LENGTH)
                    String name,
            @Schema(format = "email", maxLength = EMAIL_MAX_LENGTH, requiredMode = RequiredMode.REQUIRED)
                    @NotNull
                    @Email
                    @Size(max = EMAIL_MAX_LENGTH)
                    String email,
            @Schema(
                            minLength = 8,
                            maxLength = PASSWORD_MAX_LENGTH,
                            description = "8 characters to 72 bytes",
                            requiredMode = RequiredMode.REQUIRED)
                    @NotNull
                    @Size(max = PASSWORD_MAX_LENGTH)
                    String password,
            @Schema(minimum = "0", maximum = "150", nullable = true, description = "null for none")
                    @Min(0)
                    @Max(AGE_MAX)
                    Integer age) {}

    @Schema(name = "LoginInput")
    public record LoginRequest(
            @Schema(format = "email", requiredMode = RequiredMode.REQUIRED) @NotNull @Email String email,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull String password) {}

    @Schema(name = "ForgotPasswordInput")
    public record ForgotPasswordRequest(
            @Schema(format = "email", requiredMode = RequiredMode.REQUIRED) @NotNull @Email String email) {}

    @Schema(name = "ResetPasswordInput")
    public record ResetPasswordRequest(
            @Schema(description = "The token of the password reset link", requiredMode = RequiredMode.REQUIRED)
                    @NotNull
                    String token,
            @Schema(
                            minLength = 8,
                            maxLength = PASSWORD_MAX_LENGTH,
                            description = "8 characters to 72 bytes",
                            requiredMode = RequiredMode.REQUIRED)
                    @NotNull
                    @Size(max = PASSWORD_MAX_LENGTH)
                    String newPassword,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull String confirmPassword) {}
}
