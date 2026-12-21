package com.benjsicam.blog.gateway.auth;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The links of forgotten passwords. A link carries a token, {@code <user id>.<random>}, that works
 * once, for {@value #TTL_MINUTES} minutes, and only while it is the account's latest. Redis keeps
 * only its hash, so that a copy of Redis cannot reset passwords.
 *
 * <p>Using a token moves it aside (pending) until the reset succeeds, which discards it, or fails
 * before the password changed, which restores it: so a typo or a failure does not cost the user
 * their link, and the link cannot be used twice at once.
 */
public class PasswordResets {

    public static final int TTL_MINUTES = 30;

    private static final Duration TTL = Duration.ofMinutes(TTL_MINUTES);

    // Moves the token aside for the reset, if it is the account's current one
    private static final RedisScript<Long> CONSUME =
            RedisScript.of(
                    """
                    if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
                    redis.call('RENAME', KEYS[1], KEYS[2])
                    return 1
                    """,
                    Long.class);

    // Puts a used token back, with its original deadline: only while it is still pending (not
    // revoked or expired) and the account has had no new link since
    private static final RedisScript<Long> RESTORE =
            RedisScript.of(
                    """
                    if redis.call('GET', KEYS[2]) ~= ARGV[1] or redis.call('EXISTS', KEYS[1]) == 1 then return 0 end
                    redis.call('RENAME', KEYS[2], KEYS[1])
                    return 1
                    """,
                    Long.class);

    // Forgets a used token once its reset has succeeded, unless another reset has used a newer one
    // since
    private static final RedisScript<Long> DISCARD =
            RedisScript.of(
                    """
                    if redis.call('GET', KEYS[1]) == ARGV[1] then redis.call('DEL', KEYS[1]) end
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final URI resetPage;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param resetPage the page of the web app where users choose a new password ({@code
     *     PASSWORD_RESET_URL}): the gateway does not start without it
     */
    public PasswordResets(StringRedisTemplate redis, URI resetPage) {
        if (resetPage == null || resetPage.getHost() == null) {
            throw new IllegalStateException(
                    "PASSWORD_RESET_URL must be the URL of the page where users choose a new password");
        }
        if (!"http".equals(resetPage.getScheme()) && !"https".equals(resetPage.getScheme())) {
            throw new IllegalStateException("PASSWORD_RESET_URL must be an http(s) URL");
        }
        this.redis = redis;
        this.resetPage = resetPage;
    }

    /** A used token: its account, and what to do with it once the reset has succeeded or failed. */
    public final class Claim {

        private final String userId;
        private final String hash;

        private Claim(String userId, String hash) {
            this.userId = userId;
            this.hash = hash;
        }

        public String userId() {
            return userId;
        }

        /**
         * Makes the token work again until its deadline, for a reset that failed before the
         * password changed.
         */
        public void restore() {
            redis.execute(
                    RESTORE,
                    List.of(
                            RedisKeys.passwordReset(userId),
                            RedisKeys.pendingPasswordReset(userId)),
                    hash);
        }

        /** Forgets the token for good, once the password has changed. */
        public void discard() {
            redis.execute(DISCARD, List.of(RedisKeys.pendingPasswordReset(userId)), hash);
        }
    }

    /** A new reset link for the account, which replaces any link it had before. */
    public String create(String userId) {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token =
                userId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        redis.opsForValue().set(RedisKeys.passwordReset(userId), hash(token), TTL);
        return UriComponentsBuilder.fromUri(resetPage)
                .replaceQueryParam("token", token)
                .build()
                .toUriString();
    }

    /** Uses a token: its claim if it is the current token of its account, or empty. */
    public Optional<Claim> consume(String token) {
        int dot = token.lastIndexOf('.');
        if (dot <= 0) {
            return Optional.empty();
        }
        String userId = token.substring(0, dot);
        String hash = hash(token);
        Long consumed =
                redis.execute(
                        CONSUME,
                        List.of(
                                RedisKeys.passwordReset(userId),
                                RedisKeys.pendingPasswordReset(userId)),
                        hash);
        return consumed != null && consumed == 1
                ? Optional.of(new Claim(userId, hash))
                : Optional.empty();
    }

    /** Makes every link of the account stop working, as when its email or password changes. */
    public void revoke(String userId) {
        redis.delete(
                List.of(RedisKeys.passwordReset(userId), RedisKeys.pendingPasswordReset(userId)));
    }

    private static String hash(String token) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
