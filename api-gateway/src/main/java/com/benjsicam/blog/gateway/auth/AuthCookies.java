package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.auth.AuthService.SessionTokens;
import com.benjsicam.blog.gateway.auth.AuthTokens.IssuedToken;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.util.WebUtils;

/**
 * The cookies that carry the tokens of a session: HTTP only, so that scripts cannot read them,
 * SameSite=Strict, so that other sites cannot send them, and Secure in production. Each expires
 * with its token.
 */
public class AuthCookies {

    public static final String ACCESS_TOKEN = "access-token";
    public static final String REFRESH_TOKEN = "refresh-token";

    private final boolean secure;
    private final Clock clock;

    public AuthCookies(boolean secure, Clock clock) {
        this.secure = secure;
        this.clock = clock;
    }

    /** The value of a cookie of the request, or {@code null}. */
    public static String read(HttpServletRequest request, String name) {
        Cookie cookie = WebUtils.getCookie(request, name);
        return cookie == null ? null : cookie.getValue();
    }

    public void set(HttpServletResponse response, SessionTokens tokens) {
        add(response, ACCESS_TOKEN, tokens.accessToken());
        add(response, REFRESH_TOKEN, tokens.refreshToken());
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(
                HttpHeaders.SET_COOKIE, cookie(ACCESS_TOKEN, "", Duration.ZERO).toString());
        response.addHeader(
                HttpHeaders.SET_COOKIE, cookie(REFRESH_TOKEN, "", Duration.ZERO).toString());
    }

    private void add(HttpServletResponse response, String name, IssuedToken token) {
        // In whole seconds, rounded up: the token was issued a moment ago, and expires a whole
        // lifetime after that
        long millis = Duration.between(clock.instant(), token.expiresAt()).toMillis();
        Duration maxAge = Duration.ofSeconds(Math.max(0, (millis + 999) / 1000));
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(name, token.value(), maxAge).toString());
    }

    private ResponseCookie cookie(String name, String value, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
