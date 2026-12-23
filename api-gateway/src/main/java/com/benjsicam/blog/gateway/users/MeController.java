package com.benjsicam.blog.gateway.users;

import com.benjsicam.blog.gateway.auth.AuthCookies;
import com.benjsicam.blog.gateway.auth.AuthService;
import com.benjsicam.blog.gateway.auth.PasswordResets;
import com.benjsicam.blog.gateway.auth.Passwords;
import com.benjsicam.blog.gateway.auth.RateLimit;
import com.benjsicam.blog.gateway.auth.RateLimiter;
import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.mail.Mailer;
import com.benjsicam.blog.gateway.openapi.ApiErrors;
import com.benjsicam.blog.gateway.openapi.SignedIn;
import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.gateway.users.MeRequests.UpdateEmailRequest;
import com.benjsicam.blog.gateway.users.MeRequests.UpdatePasswordRequest;
import com.benjsicam.blog.gateway.users.MeRequests.UpdateProfileRequest;
import com.benjsicam.blog.proto.comment.CommentsServiceGrpc.CommentsServiceBlockingStub;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.post.PostsServiceGrpc.PostsServiceBlockingStub;
import com.benjsicam.blog.proto.user.UpdateUserInput;
import com.benjsicam.blog.proto.user.User;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import com.google.protobuf.FieldMask;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's account: its profile, email, password, and deleting it. */
@RestController
@RequestMapping("/me")
@Tag(name = "me")
public class MeController {

    private static final Logger log = LoggerFactory.getLogger(MeController.class);

    private final UsersServiceBlockingStub users;
    private final PostsServiceBlockingStub posts;
    private final CommentsServiceBlockingStub comments;
    private final AuthService auth;
    private final AuthCookies cookies;
    private final Passwords passwords;
    private final PasswordResets passwordResets;
    private final RateLimiter rateLimiter;
    private final Mailer mailer;

    public MeController(
            UsersServiceBlockingStub users,
            PostsServiceBlockingStub posts,
            CommentsServiceBlockingStub comments,
            AuthService auth,
            AuthCookies cookies,
            Passwords passwords,
            PasswordResets passwordResets,
            RateLimiter rateLimiter,
            Mailer mailer) {
        this.users = users;
        this.posts = posts;
        this.comments = comments;
        this.auth = auth;
        this.cookies = cookies;
        this.passwords = passwords;
        this.passwordResets = passwordResets;
        this.rateLimiter = rateLimiter;
        this.mailer = mailer;
    }

    @GetMapping
    @Operation(summary = "Get the signed-in user")
    @SignedIn
    public UserDto getProfile(@AuthenticationPrincipal UserDto user) {
        return user;
    }

    @PatchMapping
    @Operation(
            summary = "Update the profile",
            description = "Changes the name or age, and mails the account the fields that changed.")
    @SignedIn
    @ApiErrors(400)
    public UserDto updateProfile(
            @AuthenticationPrincipal UserDto user, @Valid @RequestBody UpdateProfileRequest data) {
        // The fields whose value differs from the account's, before the update
        List<String> changes = new ArrayList<>();
        if (data.fields().contains("name") && !data.getName().equals(user.name())) {
            changes.add("name");
        }
        if (data.fields().contains("age") && !Objects.equals(data.getAge(), user.age())) {
            changes.add("age");
        }
        User.Builder changed = User.newBuilder();
        if (data.getName() != null) {
            changed.setName(data.getName());
        }
        if (data.getAge() != null) {
            changed.setAge(data.getAge());
        }
        User updated =
                users.update(
                        UpdateUserInput.newBuilder()
                                .setId(user.id())
                                .setData(changed)
                                .setUpdateMask(FieldMask.newBuilder().addAllPaths(data.fields()))
                                .build());
        if (!changes.isEmpty()) {
            mailer.send(
                    Mailer.Template.PROFILE_UPDATED,
                    updated.getEmail(),
                    Map.of("name", updated.getName(), "changes", changes));
        }
        return UserDto.from(updated);
    }

    @PutMapping("/email")
    @Operation(
            summary = "Change the email",
            description =
                    "Checks the current password, then ends every session and access token of the account on"
                            + " every device, and gives this one new cookies. Mails the new address and the previous one.")
    @SignedIn
    @ApiErrors({400, 429})
    public UserDto updateEmail(
            @AuthenticationPrincipal UserDto user,
            @Valid @RequestBody UpdateEmailRequest data,
            HttpServletResponse response) {
        RateLimiter.Hit passwordCheck = RateLimit.PASSWORD_CHECK_PER_ACCOUNT.hit(user.id());
        rateLimiter.consume(passwordCheck);
        if (!isCurrentPassword(user.id(), data.currentPassword())) {
            throw ApiError.userInput(ErrorMessages.UPDATE_EMAIL_FAILED);
        }
        if (users.count(
                                Query.newBuilder()
                                        .setWhere(Json.whereEquals("email", data.email()))
                                        .build())
                        .getCount()
                > 0) {
            throw ApiError.userInput(ErrorMessages.EMAIL_TAKEN);
        }
        User updated =
                GrpcErrors.unlessAlreadyExists(
                        () ->
                                users.update(
                                        UpdateUserInput.newBuilder()
                                                .setId(user.id())
                                                .setData(User.newBuilder().setEmail(data.email()))
                                                .setUpdateMask(
                                                        FieldMask.newBuilder().addPaths("email"))
                                                .build()),
                        ApiError.userInput(ErrorMessages.EMAIL_TAKEN));
        rateLimiter.reset(passwordCheck);
        revokeOtherSessions(user.id(), response);
        mailer.send(
                Mailer.Template.EMAIL_CHANGED,
                updated.getEmail(),
                Map.of("name", updated.getName()));
        mailer.send(
                Mailer.Template.EMAIL_CHANGED_PREVIOUS,
                user.email(),
                Map.of("name", updated.getName()));
        return UserDto.from(updated);
    }

    @PutMapping("/password")
    @Operation(
            summary = "Change the password",
            description =
                    "Checks the current password, then ends every session and access token of the account on"
                            + " every device, and gives this one new cookies.")
    @SignedIn
    @ApiErrors({400, 429})
    public UserDto updatePassword(
            @AuthenticationPrincipal UserDto user,
            @Valid @RequestBody UpdatePasswordRequest data,
            HttpServletResponse response) {
        RateLimiter.Hit passwordCheck = RateLimit.PASSWORD_CHECK_PER_ACCOUNT.hit(user.id());
        rateLimiter.consume(passwordCheck);
        if (!isCurrentPassword(user.id(), data.currentPassword())
                || !data.newPassword().equals(data.confirmPassword())) {
            throw ApiError.userInput(ErrorMessages.UPDATE_PASSWORD_FAILED);
        }
        String passwordHash = passwords.hash(data.newPassword());
        User updated =
                users.update(
                        UpdateUserInput.newBuilder()
                                .setId(user.id())
                                .setData(User.newBuilder().setPassword(passwordHash))
                                .setUpdateMask(FieldMask.newBuilder().addPaths("password"))
                                .build());
        rateLimiter.reset(passwordCheck);
        revokeOtherSessions(user.id(), response);
        mailer.send(
                Mailer.Template.PASSWORD_CHANGED,
                updated.getEmail(),
                Map.of("name", updated.getName()));
        return UserDto.from(updated);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Delete the account",
            description =
                    "With everything it wrote: its posts, the comments on them and its comments. Every session"
                            + " ends, on every device.")
    @SignedIn
    public void deleteAccount(@AuthenticationPrincipal UserDto user, HttpServletResponse response) {
        // The comments others left on its posts, its own comments, its posts, then the account
        comments.deleteMany(where("postAuthor", user.id()));
        comments.deleteMany(where("author", user.id()));
        posts.deleteMany(where("author", user.id()));
        users.deleteMany(where("id", user.id()));
        cookies.clear(response);
        try {
            auth.revokeSessions(user.id());
        } catch (RuntimeException e) {
            // The account is gone: its tokens name no user, and are refused for that
            log.atError().setCause(e).log("Failed to revoke the sessions of a deleted account");
        }
    }

    /**
     * Whether a password is the account's, checked against the hash read for it now (findFirst,
     * which returns it), not the cached account.
     */
    private boolean isCurrentPassword(String userId, String password) {
        Optional<User> account =
                GrpcErrors.ifFound(() ->
                        users.findFirst(
                                Query.newBuilder()
                                        .setWhere(Json.whereEquals("id", userId))
                                        .addSelect("password")
                                        .build()));
        return account.isPresent() && passwords.matches(password, account.get().getPassword());
    }

    /**
     * Ends every other session of the account, and every reset link, and gives this device new
     * cookies.
     */
    private void revokeOtherSessions(String userId, HttpServletResponse response) {
        AuthService.SessionTokens tokens = auth.revokeAllSessions(userId);
        passwordResets.revoke(userId);
        cookies.set(response, tokens);
    }

    private static Query where(String field, String value) {
        return Query.newBuilder().setWhere(Json.whereEquals(field, value)).build();
    }
}
