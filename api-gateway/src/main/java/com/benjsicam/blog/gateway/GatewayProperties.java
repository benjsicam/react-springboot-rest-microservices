package com.benjsicam.blog.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The settings of the gateway, from the environment variables the gateway has always read (see
 * application.yaml).
 *
 * @param corsOrigins the origins (scheme, host and port) other than the gateway's own that browsers
 *     may call the API from with the user's cookies, from the comma-separated {@code CORS_ORIGINS};
 *     none by default
 * @param trustProxy which proxies to believe about the client's address ({@code TRUST_PROXY}, see
 *     {@link com.benjsicam.blog.gateway.http.ClientAddresses})
 * @param passwordResetUrl the page of the web app where users choose a new password: a reset link
 *     is this URL with the token in its {@code token} query parameter
 * @param secureCookies whether the auth cookies are sent over HTTPS only (in production)
 * @param eventsChannel the prefix of the Redis pub/sub channels of live events, which keeps
 *     environments that share a Redis apart
 * @param jwt how the access and refresh tokens are signed
 */
@ConfigurationProperties("blog.gateway")
public record GatewayProperties(
        @DefaultValue List<String> corsOrigins,
        @DefaultValue("") String trustProxy,
        URI passwordResetUrl,
        @DefaultValue("false") boolean secureCookies,
        @DefaultValue("development:events:") String eventsChannel,
        Jwt jwt) {

    /**
     * @param accessTokenSecret the HMAC secret of the access tokens (at least 32 bytes)
     * @param refreshTokenSecret the HMAC secret of the refresh tokens (at least 32 bytes), another
     *     than the access tokens'
     * @param issuer the {@code iss} of the tokens, which they must carry
     * @param audience the {@code aud} of the tokens, which they must carry
     * @param accessTokenTtl how long an access token works
     * @param refreshTokenTtl how long a refresh token works, and so a session without a visit
     */
    public record Jwt(
            String accessTokenSecret,
            String refreshTokenSecret,
            String issuer,
            String audience,
            @DefaultValue("30m") Duration accessTokenTtl,
            @DefaultValue("48h") Duration refreshTokenTtl) {}
}
