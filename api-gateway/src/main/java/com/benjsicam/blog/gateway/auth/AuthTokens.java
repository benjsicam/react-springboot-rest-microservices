package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.GatewayProperties;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Signs and verifies the two tokens of a session, as JWTs signed with HMAC-SHA256, each with its
 * own secret: an access token, which signs its requests in, and a refresh token, which gets new
 * tokens. Both name the user ({@code sub}) and carry the version of the account's tokens ({@code
 * ver}); a refresh token also names its session ({@code fam}) and itself ({@code jti}). They carry
 * nothing personal, such as an email.
 */
public class AuthTokens {

    static final String VERSION_CLAIM = "ver";
    static final String SESSION_CLAIM = "fam";
    static final String USER_CLAIM = "user";

    /** HMAC-SHA256 needs a key of at least 256 bits. */
    private static final int MIN_SECRET_BYTES = 32;

    private final GatewayProperties.Jwt settings;
    private final Clock clock;
    private final JwtEncoder accessTokenEncoder;
    private final JwtEncoder refreshTokenEncoder;
    private final JwtDecoder accessTokenDecoder;
    private final JwtDecoder refreshTokenDecoder;

    public AuthTokens(GatewayProperties.Jwt settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
        SecretKey accessKey = key("JWT_ACCESSTOKEN_SECRET", settings.accessTokenSecret());
        SecretKey refreshKey = key("JWT_REFRESHTOKEN_SECRET", settings.refreshTokenSecret());
        this.accessTokenEncoder = encoder(accessKey);
        this.refreshTokenEncoder = encoder(refreshKey);
        this.accessTokenDecoder = decoder(accessKey);
        this.refreshTokenDecoder = decoder(refreshKey);
    }

    /** A token, and when it stops working (when its cookie expires too). */
    public record IssuedToken(String value, Instant expiresAt) {}

    /**
     * What a valid access token says: whose it is, and the version of the account's tokens it was
     * issued at.
     */
    public record AccessClaims(String userId, long version) {}

    /** What a valid refresh token says. */
    public record RefreshClaims(String userId, String session, String tokenId, long version) {}

    public IssuedToken issueAccessToken(String userId, long version) {
        JwtClaimsSet claims =
                claims(userId, settings.accessTokenTtl())
                        .claim(USER_CLAIM, userId)
                        .claim(VERSION_CLAIM, version)
                        .build();
        return sign(accessTokenEncoder, claims);
    }

    public IssuedToken issueRefreshToken(
            String userId, String session, String tokenId, long version) {
        JwtClaimsSet claims =
                claims(userId, settings.refreshTokenTtl())
                        .id(tokenId)
                        .claim(SESSION_CLAIM, session)
                        .claim(VERSION_CLAIM, version)
                        .build();
        return sign(refreshTokenEncoder, claims);
    }

    /**
     * The claims of a valid access token; one that is not (forged, expired, another kind) throws
     * JwtException.
     */
    public AccessClaims verifyAccessToken(String token) {
        Jwt jwt = accessTokenDecoder.decode(token);
        return new AccessClaims(jwt.getSubject(), versionOf(jwt));
    }

    /**
     * The claims of a valid refresh token; one that is not, or lacks a session or an id (as one
     * issued before sessions existed), throws JwtException.
     */
    public RefreshClaims verifyRefreshToken(String token) {
        Jwt jwt = refreshTokenDecoder.decode(token);
        String session = jwt.getClaimAsString(SESSION_CLAIM);
        if (session == null || jwt.getId() == null) {
            throw new JwtException("The refresh token has no session");
        }
        return new RefreshClaims(jwt.getSubject(), session, jwt.getId(), versionOf(jwt));
    }

    /**
     * The version of a token; tokens issued before versions existed have none, and count as version
     * 0.
     */
    private static long versionOf(Jwt jwt) {
        Object version = jwt.getClaim(VERSION_CLAIM);
        return version instanceof Number number ? number.longValue() : 0;
    }

    private JwtClaimsSet.Builder claims(String userId, Duration ttl) {
        Instant now = clock.instant();
        return JwtClaimsSet.builder()
                .subject(userId)
                .issuer(settings.issuer())
                .audience(List.of(settings.audience()))
                .issuedAt(now)
                .expiresAt(now.plus(ttl));
    }

    private static IssuedToken sign(JwtEncoder encoder, JwtClaimsSet claims) {
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(header, claims));
        return new IssuedToken(jwt.getTokenValue(), claims.getExpiresAt());
    }

    private static SecretKey key(String variable, String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    variable
                            + " must be set, to a secret of at least "
                            + MIN_SECRET_BYTES
                            + " bytes");
        }
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private static JwtEncoder encoder(SecretKey key) {
        return NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
    }

    private JwtDecoder decoder(SecretKey key) {
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        List<OAuth2TokenValidator<Jwt>> validators =
                List.of(
                        timestamps,
                        new JwtIssuerValidator(settings.issuer()),
                        new JwtClaimValidator<List<String>>(
                                JwtClaimNames.AUD,
                                audience ->
                                        audience != null && audience.contains(settings.audience())),
                        new JwtClaimValidator<String>(
                                JwtClaimNames.SUB,
                                subject -> subject != null && !subject.isBlank()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }
}
