package com.benjsicam.blog.gateway.auth;

/**
 * The keys the gateway keeps in Redis, all under {@value #PREFIX} so that the gateway can share a
 * Redis with other applications.
 */
final class RedisKeys {

    static final String PREFIX = "gateway:";

    private RedisKeys() {}

    /** The version of an account's tokens (see {@link TokenVersions}). */
    static String tokenVersion(String userId) {
        return PREFIX + "token-version:" + userId;
    }

    /** The current refresh token of a session (see {@link RefreshSessions}). */
    static String refreshSession(String session) {
        return PREFIX + "refresh:" + session;
    }

    /** The hash of an account's password reset token (see {@link PasswordResets}). */
    static String passwordReset(String userId) {
        return PREFIX + "password-reset:" + userId;
    }

    /** A password reset token being used (see {@link PasswordResets}). */
    static String pendingPasswordReset(String userId) {
        return PREFIX + "password-reset-pending:" + userId;
    }

    /** The count of a rate limit's window (see {@link RateLimiter}). */
    static String rateLimit(String name, String key) {
        return PREFIX + "ratelimit:" + name + ":" + key;
    }
}
