package com.benjsicam.blog.gateway.auth;

import java.time.Duration;

/**
 * The rate limits of the API: how many hits a key (a client address, an account) gets per window.
 */
public enum RateLimit {
    LOGIN_PER_IP("loginPerIp", 50, Duration.ofMinutes(15)),
    LOGIN_FAILURES_PER_ACCOUNT_AND_IP("loginFailuresPerAccountAndIp", 10, Duration.ofMinutes(15)),
    LOGIN_FAILURES_PER_ACCOUNT("loginFailuresPerAccount", 100, Duration.ofMinutes(15)),
    SIGNUP_PER_IP("signupPerIp", 10, Duration.ofMinutes(60)),
    REFRESH_PER_IP("refreshPerIp", 120, Duration.ofMinutes(15)),
    PASSWORD_CHECK_PER_ACCOUNT("passwordCheckPerAccount", 10, Duration.ofMinutes(15)),
    FORGOT_PASSWORD_PER_IP("forgotPasswordPerIp", 10, Duration.ofMinutes(60)),
    FORGOT_PASSWORD_PER_ACCOUNT("forgotPasswordPerAccount", 3, Duration.ofMinutes(60)),
    RESET_PASSWORD_PER_IP("resetPasswordPerIp", 20, Duration.ofMinutes(15)),
    SEARCH_PER_IP("searchPerIp", 120, Duration.ofMinutes(1));

    private final String key;
    private final int limit;
    private final Duration window;

    RateLimit(String key, int limit, Duration window) {
        this.key = key;
        this.limit = limit;
        this.window = window;
    }

    /** The name of the limit in its Redis keys and in the logs. */
    public String key() {
        return key;
    }

    public int limit() {
        return limit;
    }

    public Duration window() {
        return window;
    }

    /** A hit of this limit for a key, such as a client address. */
    public RateLimiter.Hit hit(String subject) {
        return new RateLimiter.Hit(this, subject);
    }
}
