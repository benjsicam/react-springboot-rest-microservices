package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.auth.AuthRequests.ForgotPasswordRequest;
import com.benjsicam.blog.gateway.auth.AuthRequests.LoginRequest;
import com.benjsicam.blog.gateway.auth.AuthRequests.ResetPasswordRequest;
import com.benjsicam.blog.gateway.auth.AuthRequests.SignupRequest;
import com.benjsicam.blog.gateway.auth.AuthService.SessionTokens;
import com.benjsicam.blog.gateway.auth.AuthTokens.RefreshClaims;
import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ClientAddresses;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import com.benjsicam.blog.gateway.mail.Mailer;
import com.benjsicam.blog.gateway.openapi.ApiErrors;
import com.benjsicam.blog.gateway.query.Json;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.user.CreateUserInput;
import com.benjsicam.blog.proto.user.UpdateUserInput;
import com.benjsicam.blog.proto.user.User;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import com.google.protobuf.FieldMask;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Accounts and sessions: signing up, logging in and out, refreshing a session, and resetting a password. */
@RestController
@RequestMapping("/auth")
@Tag(name = "auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final UsersServiceBlockingStub users;
    private final AuthService auth;
    private final AuthCookies cookies;
    private final RateLimiter rateLimiter;
    private final Passwords passwords;
    private final PasswordResets passwordResets;
    private final Mailer mailer;
    private final AsyncTaskExecutor executor;

    public AuthController(
            UsersServiceBlockingStub users,
            AuthService auth,
            AuthCookies cookies,
            RateLimiter rateLimiter,
            Passwords passwords,
            PasswordResets passwordResets,
            Mailer mailer,
            @Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor) {
        this.users = users;
        this.auth = auth;
        this.cookies = cookies;
        this.rateLimiter = rateLimiter;
        this.passwords = passwords;
        this.passwordResets = passwordResets;
        this.mailer = mailer;
        this.executor = executor;
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "Create an account",
            description = "Mails a welcome. Log in afterwards to start a session.")
    @ApiErrors({400, 429})
    public UserDto signup(@Valid @RequestBody SignupRequest data, HttpServletRequest request) {
        rateLimiter.consume(RateLimit.SIGNUP_PER_IP.hit(ClientAddresses.of(request)));
        if (users.count(byEmail(data.email())).getCount() > 0) {
            throw ApiError.userInput(ErrorMessages.EMAIL_TAKEN);
        }
        CreateUserInput.Builder input =
                CreateUserInput.newBuilder()
                        .setName(data.name())
                        .setEmail(data.email())
                        .setPassword(passwords.hash(data.password()));
        if (data.age() != null) {
            input.setAge(data.age());
        }
        // The users service's unique index on email refuses a signup that raced another for the
        // same email
        User user =
                GrpcErrors.unlessAlreadyExists(
                        () -> users.create(input.build()),
                        ApiError.userInput(ErrorMessages.EMAIL_TAKEN));
        mailer.send(Mailer.Template.WELCOME, user.getEmail(), Map.of("name", user.getName()));
        return UserDto.from(user);
    }

    @PostMapping("/login")
    @Operation(
            summary = "Log in",
            description =
                    "Starts a session: sets the access token and refresh token cookies (HTTP only,"
                            + " SameSite=Strict).")
    @ApiErrors({400, 429})
    public UserDto login(
            @Valid @RequestBody LoginRequest data,
            HttpServletRequest request,
            HttpServletResponse response) {
        String account = RateLimiter.accountKey(data.email());
        String ip = ClientAddresses.of(request);
        RateLimiter.Hit[] failures = {
            RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.hit(account + ":" + ip),
            RateLimit.LOGIN_FAILURES_PER_ACCOUNT.hit(account)
        };
        // Checked before the account is looked up, and the same for every email, known or not. Each
        // attempt reserves
        // a failure against the account at once, so that parallel attempts cannot all pass a limit
        // that none has
        // reached yet; a login that works gives its reservation back (with the counts cleared):
        // only failures count
        rateLimiter.consume(RateLimit.LOGIN_PER_IP.hit(ip));
        rateLimiter.reserve(failures);

        // An unknown email gets the same answer, after the same work, as a wrong password, so that
        // neither the
        // message nor the response time tells whether an account exists
        Optional<User> user;
        long version = 0;
        boolean passwordMatches;
        try {
            user = GrpcErrors.ifFound(() -> users.findFirst(byEmail(data.email())));
            if (user.isPresent()) {
                // Read before the password is checked: a reset that changes the password after the
                // lookup revokes it
                version = auth.tokenVersion(user.get().getId());
                passwordMatches = passwords.matches(data.password(), user.get().getPassword());
            } else {
                passwordMatches = passwords.matchesNone(data.password());
            }
        } catch (RuntimeException e) {
            // Not a failed login, but a failed check: it does not count against the account
            try {
                rateLimiter.release(failures);
            } catch (RuntimeException releaseError) {
                log.atError().setCause(releaseError).log("Failed to release a login reservation");
            }
            throw e;
        }
        if (user.isEmpty() || !passwordMatches) {
            // The account key (a hash of the email) ties failures together without keeping the
            // email in the logs
            log.atWarn().addKeyValue("account", account).log("Login failed");
            throw ApiError.userInput(ErrorMessages.LOGIN_FAILED);
        }
        for (RateLimiter.Hit failure : failures) {
            rateLimiter.reset(failure);
        }
        cookies.set(response, auth.startSession(user.get().getId(), version));
        return UserDto.from(user.get());
    }

    @PostMapping("/refresh")
    @Operation(
            summary = "Refresh the session",
            description =
                    "Replaces both cookies. A refresh token works once: one used a second time (a copy,"
                            + " possibly stolen) ends its session, and both holders must log in again.",
            security = @SecurityRequirement(name = AuthCookies.REFRESH_TOKEN))
    @ApiErrors({401, 429})
    public UserDto refresh(HttpServletRequest request, HttpServletResponse response) {
        RefreshClaims claims = refreshClaims(request);
        User user =
                GrpcErrors.ifFound(() -> users.findUnique(idOf(claims.userId())))
                        .orElseThrow(ApiError::unauthenticated);
        rateLimiter.consume(RateLimit.REFRESH_PER_IP.hit(ClientAddresses.of(request)));
        Optional<SessionTokens> tokens = auth.rotateSession(claims);
        // A refresh token works once. A second use means two holders, one of them possibly a thief:
        // the session was
        // revoked, and both must log in again.
        if (tokens.isEmpty()) {
            log.atWarn()
                    .addKeyValue("userId", claims.userId())
                    .log("Refresh token reused: session revoked");
            cookies.clear(response);
            throw ApiError.unauthenticated();
        }
        cookies.set(response, tokens.get());
        return UserDto.from(user);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Log out",
            description =
                    "Ends the session of the refresh token cookie, so that a copy of it stops working, and"
                            + " clears the cookies.")
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        auth.endSession(AuthCookies.read(request, AuthCookies.REFRESH_TOKEN));
        cookies.clear(response);
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            summary = "Ask for a password reset link",
            description =
                    "Mails a link to reset the password, valid for 30 minutes, if the email has an account."
                            + " The answer is the same either way.")
    @ApiErrors({400, 429})
    public void forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest data, HttpServletRequest request) {
        rateLimiter.consume(
                RateLimit.FORGOT_PASSWORD_PER_IP.hit(ClientAddresses.of(request)),
                RateLimit.FORGOT_PASSWORD_PER_ACCOUNT.hit(RateLimiter.accountKey(data.email())));
        // Answered before the account is looked up, so that the response time does not tell whether
        // it exists
        CompletableFuture.runAsync(() -> mailPasswordReset(data.email()), executor);
    }

    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Reset the password",
            description =
                    "Sets a new password with the token of a reset link, which then stops working, and ends"
                            + " every session of the account.")
    @ApiErrors({400, 429})
    public void resetPassword(
            @Valid @RequestBody ResetPasswordRequest data, HttpServletRequest request) {
        String ip = ClientAddresses.of(request);
        rateLimiter.consume(RateLimit.RESET_PASSWORD_PER_IP.hit(ip));
        // Before the token is used up, so that a typo does not cost the user their link
        if (!data.newPassword().equals(data.confirmPassword())) {
            throw ApiError.userInput(ErrorMessages.RESET_PASSWORD_FAILED);
        }
        // Also before the token is used up, and before anyone is signed out: a password that is too
        // short changes
        // nothing
        String passwordHash = passwords.hash(data.newPassword());
        PasswordResets.Claim claim =
                passwordResets
                        .consume(data.token())
                        .orElseThrow(() -> ApiError.userInput(ErrorMessages.INVALID_RESET_LINK));
        String userId = claim.userId();

        Optional<User> user;
        try {
            // Every session and access token ends before the password changes: if Redis fails, the
            // password stays as
            // it was, rather than changing while stolen sessions carry on
            auth.revokeSessions(userId);
            user =
                    GrpcErrors.ifFound(() ->
                            users.update(
                                    UpdateUserInput.newBuilder()
                                            .setId(userId)
                                            .setData(User.newBuilder().setPassword(passwordHash))
                                            .setUpdateMask(
                                                    FieldMask.newBuilder().addPaths("password"))
                                            .build()));
        } catch (RuntimeException e) {
            // The password did not change: the link works again, until its deadline, so that the
            // user can retry
            try {
                claim.restore();
            } catch (RuntimeException restoreError) {
                log.atError().setCause(restoreError).log("Failed to restore a password reset link");
            }
            throw e;
        }
        try {
            claim.discard();
        } catch (RuntimeException discardError) {
            log.atError()
                    .setCause(discardError)
                    .log("Failed to discard a used password reset link");
        }
        // The account was deleted since the link was sent
        if (user.isEmpty()) {
            throw ApiError.userInput(ErrorMessages.INVALID_RESET_LINK);
        }
        // And again once it has: a login that checked the old password while it was changing gets
        // no lasting session
        auth.revokeSessions(userId);
        // Whoever locked the account out with wrong passwords no longer stops its owner from
        // logging in
        String account = RateLimiter.accountKey(user.get().getEmail());
        rateLimiter.reset(RateLimit.LOGIN_FAILURES_PER_ACCOUNT.hit(account));
        rateLimiter.reset(RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.hit(account + ":" + ip));
        mailer.send(
                Mailer.Template.PASSWORD_CHANGED,
                user.get().getEmail(),
                Map.of("name", user.get().getName()));
    }

    /** The claims of the refresh token cookie, if it is valid, of the account's current token version. */
    private RefreshClaims refreshClaims(HttpServletRequest request) {
        String token = AuthCookies.read(request, AuthCookies.REFRESH_TOKEN);
        if (token == null || token.isEmpty()) {
            throw ApiError.unauthenticated();
        }
        RefreshClaims claims;
        try {
            claims = auth.verifyRefreshToken(token);
        } catch (JwtException e) {
            throw ApiError.unauthenticated();
        }
        if (!auth.isCurrentVersion(claims.userId(), claims.version())) {
            throw ApiError.unauthenticated();
        }
        return claims;
    }

    private void mailPasswordReset(String email) {
        try {
            Optional<User> user = GrpcErrors.ifFound(() -> users.findFirst(byEmail(email)));
            if (user.isEmpty()) {
                return;
            }
            String resetUrl = passwordResets.create(user.get().getId());
            mailer.send(
                    Mailer.Template.PASSWORD_RESET,
                    user.get().getEmail(),
                    Map.of(
                            "name",
                            user.get().getName(),
                            "resetUrl",
                            resetUrl,
                            "expiresInMinutes",
                            PasswordResets.TTL_MINUTES));
        } catch (RuntimeException e) {
            log.atError().setCause(e).log("Password reset not sent");
        }
    }

    private static Query byEmail(String email) {
        return Query.newBuilder().setWhere(Json.whereEquals("email", email)).build();
    }

    private static Id idOf(String id) {
        return Id.newBuilder().setId(id).build();
    }
}
