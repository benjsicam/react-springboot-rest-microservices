package com.benjsicam.blog.gateway.security;

import com.benjsicam.blog.gateway.auth.AuthCookies;
import com.benjsicam.blog.gateway.auth.AuthService;
import com.benjsicam.blog.gateway.auth.AuthTokens.AccessClaims;
import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.users.UserDto;
import com.benjsicam.blog.proto.commons.Id;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Signs a request in with its access token cookie: the user it names, if the token is valid, of the
 * account's current token version, and the account still exists. A request without the cookie is a
 * visitor's; one whose token is not valid is answered UNAUTHENTICATED, so that the client refreshes
 * its session rather than reading as a visitor. A failure to check (Redis or users-svc down) is not
 * an invalid token: it fails the request as unexpected.
 *
 * <p>Endpoints that never need a user (auth, probes, event streams, the API docs) do not read the
 * cookie, so that an expired one cannot stand in the way of logging in again.
 */
public class AccessTokenFilter extends OncePerRequestFilter {

    private final AuthService auth;
    private final UsersServiceBlockingStub users;
    private final RequestMatcher withoutUser;
    private final HandlerExceptionResolver errors;
    private final SecurityContextHolderStrategy contexts =
            SecurityContextHolder.getContextHolderStrategy();

    public AccessTokenFilter(
            AuthService auth,
            UsersServiceBlockingStub users,
            RequestMatcher withoutUser,
            HandlerExceptionResolver errors) {
        this.auth = auth;
        this.users = users;
        this.withoutUser = withoutUser;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return withoutUser.matches(request);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = AuthCookies.read(request, AuthCookies.ACCESS_TOKEN);
        if (token == null || token.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        UserDto user;
        try {
            user = authenticate(token);
        } catch (RuntimeException e) {
            errors.resolveException(request, response, null, e);
            return;
        }
        SecurityContext context = contexts.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        contexts.setContext(context);
        chain.doFilter(request, response);
    }

    private UserDto authenticate(String token) {
        AccessClaims claims;
        try {
            claims = auth.verifyAccessToken(token);
        } catch (JwtException e) {
            throw ApiError.unauthenticated();
        }
        if (!auth.isCurrentVersion(claims.userId(), claims.version())) {
            throw ApiError.unauthenticated();
        }
        Id id = Id.newBuilder().setId(claims.userId()).build();
        return GrpcErrors.ifFound(() -> users.findUnique(id))
                .map(UserDto::from)
                .orElseThrow(ApiError::unauthenticated);
    }
}
