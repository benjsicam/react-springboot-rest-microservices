package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.auth.AuthTokens.AccessClaims;
import com.benjsicam.blog.gateway.auth.AuthTokens.IssuedToken;
import com.benjsicam.blog.gateway.auth.AuthTokens.RefreshClaims;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * The sessions of the accounts: a login starts one, with an access token and a refresh token;
 * refreshing rotates its refresh token; logging out ends it; and raising the version of an
 * account's tokens ends all of them.
 */
public class AuthService {

    private final AuthTokens tokens;
    private final RefreshSessions refreshSessions;
    private final TokenVersions tokenVersions;
    private final Clock clock;

    public AuthService(
            AuthTokens tokens,
            RefreshSessions refreshSessions,
            TokenVersions tokenVersions,
            Clock clock) {
        this.tokens = tokens;
        this.refreshSessions = refreshSessions;
        this.tokenVersions = tokenVersions;
        this.clock = clock;
    }

    /** The two tokens of a session, which the auth cookies carry. */
    public record SessionTokens(IssuedToken accessToken, IssuedToken refreshToken) {}

    public AccessClaims verifyAccessToken(String token) {
        return tokens.verifyAccessToken(token);
    }

    public RefreshClaims verifyRefreshToken(String token) {
        return tokens.verifyRefreshToken(token);
    }

    public boolean isCurrentVersion(String userId, long version) {
        return version == tokenVersions.current(userId);
    }

    public long tokenVersion(String userId) {
        return tokenVersions.current(userId);
    }

    /** Starts a session with tokens of this version, read before the password was checked. */
    public SessionTokens startSession(String userId, long version) {
        String session = UUID.randomUUID().toString();
        String tokenId = UUID.randomUUID().toString();
        IssuedToken refreshToken = tokens.issueRefreshToken(userId, session, tokenId, version);
        refreshSessions.start(session, tokenId, ttlOf(refreshToken));
        return new SessionTokens(tokens.issueAccessToken(userId, version), refreshToken);
    }

    /** Ends every session of the account, on every device, and starts a new one for this device. */
    public SessionTokens revokeAllSessions(String userId) {
        return startSession(userId, tokenVersions.revokeAll(userId));
    }

    /** Ends every session of the account, on every device. */
    public void revokeSessions(String userId) {
        tokenVersions.revokeAll(userId);
    }

    /**
     * Replaces the refresh token of a session with a new one, with a new access token; empty when
     * the token presented was used before, which ends the session.
     */
    public Optional<SessionTokens> rotateSession(RefreshClaims claims) {
        String nextTokenId = UUID.randomUUID().toString();
        IssuedToken refreshToken =
                tokens.issueRefreshToken(
                        claims.userId(), claims.session(), nextTokenId, claims.version());
        if (!refreshSessions.rotate(
                claims.session(), claims.tokenId(), nextTokenId, ttlOf(refreshToken))) {
            return Optional.empty();
        }
        return Optional.of(
                new SessionTokens(
                        tokens.issueAccessToken(claims.userId(), claims.version()), refreshToken));
    }

    /**
     * Ends the session of a refresh token, so that a copy of it stops working; nothing for a token
     * that is not valid.
     */
    public void endSession(String refreshToken) {
        if (refreshToken == null || refreshToken.isEmpty()) {
            return;
        }
        try {
            refreshSessions.revoke(tokens.verifyRefreshToken(refreshToken).session());
        } catch (JwtException e) {
            // No session to end
        }
    }

    private Duration ttlOf(IssuedToken token) {
        return Duration.between(clock.instant(), token.expiresAt());
    }
}
