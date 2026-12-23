package com.benjsicam.blog.gateway.security;

import com.benjsicam.blog.gateway.GatewayProperties;
import com.benjsicam.blog.gateway.auth.AuthService;
import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.BodySizeLimitFilter;
import com.benjsicam.blog.gateway.http.CsrfCheckFilter;
import com.benjsicam.blog.gateway.http.ErrorCode;
import com.benjsicam.blog.proto.user.UsersServiceGrpc.UsersServiceBlockingStub;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.firewall.HttpStatusRequestRejectedHandler;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.header.writers.CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * The security of the API, in the order a request meets it: security headers, credentialed CORS for
 * the allowed origins only, CSRF prevention, the body size limit, the access token cookie, and the
 * endpoints that need a signed-in user. There are no server-side sessions: each request is signed
 * in by its cookie.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

    /** Swagger UI, outside production, needs inline scripts: the API itself answers JSON only. */
    private static final String CONTENT_SECURITY_POLICY =
            "default-src 'self';base-uri 'self';"
                    + "font-src 'self' https: data:;form-action 'self';frame-ancestors 'self';img-src 'self' data:;"
                    + "object-src 'none';script-src 'self';script-src-attr 'none';style-src 'self' https: 'unsafe-inline';"
                    + "upgrade-insecure-requests";

    @Bean
    SecurityFilterChain api(
            HttpSecurity http,
            GatewayProperties properties,
            AuthService auth,
            UsersServiceBlockingStub users,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors) {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> {
                    headers.frameOptions(frameOptions -> frameOptions.sameOrigin())
                            .httpStrictTransportSecurity(hsts ->
                                    hsts.requestMatcher(AnyRequestMatcher.INSTANCE)
                                            .maxAgeInSeconds(Duration.ofDays(365).toSeconds())
                                            .includeSubDomains(true))
                            .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                            .crossOriginOpenerPolicy(
                                    coop -> coop.policy(CrossOriginOpenerPolicy.SAME_ORIGIN))
                            .crossOriginResourcePolicy(
                                    corp -> corp.policy(CrossOriginResourcePolicy.SAME_ORIGIN))
                            .addHeaderWriter(new StaticHeadersWriter("Origin-Agent-Cluster", "?1"))
                            .addHeaderWriter(
                                    new StaticHeadersWriter("X-DNS-Prefetch-Control", "off"))
                            .addHeaderWriter(
                                    new StaticHeadersWriter("X-Download-Options", "noopen"))
                            .addHeaderWriter(
                                    new StaticHeadersWriter(
                                            "X-Permitted-Cross-Domain-Policies", "none"));
                    if (properties.secureCookies()) {
                        headers.contentSecurityPolicy(
                                csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY));
                    }
                })
                .exceptionHandling(exceptions ->
                        exceptions
                                .authenticationEntryPoint((request, response, exception) ->
                                        errors.resolveException(
                                                request,
                                                response,
                                                null,
                                                ApiError.unauthenticated()))
                                .accessDeniedHandler((request, response, exception) ->
                                        errors.resolveException(
                                                request,
                                                response,
                                                null,
                                                new ApiError(ErrorCode.FORBIDDEN, "Forbidden"))))
                .addFilterAt(corsFilter(properties.corsOrigins()), CorsFilter.class)
                .addFilterAfter(new CsrfCheckFilter(errors), CorsFilter.class)
                .addFilterAfter(new BodySizeLimitFilter(errors), CsrfCheckFilter.class)
                .addFilterBefore(
                        new AccessTokenFilter(auth, users, withoutUser(), errors),
                        AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(requests ->
                        requests.requestMatchers("/me", "/me/**", "/users", "/users/**")
                                .authenticated()
                                .requestMatchers(HttpMethod.POST, "/posts", "/comments")
                                .authenticated()
                                .requestMatchers(HttpMethod.PATCH, "/posts/*", "/comments/*")
                                .authenticated()
                                .requestMatchers(HttpMethod.DELETE, "/posts/*", "/comments/*")
                                .authenticated()
                                .anyRequest()
                                .permitAll());
        return http.build();
    }

    /**
     * A request the firewall refuses, such as one with an encoded slash in its path, is a bad
     * request.
     */
    @Bean
    RequestRejectedHandler requestRejectedHandler() {
        return new HttpStatusRequestRejectedHandler();
    }

    /** The endpoints that never need a user, and so do not read the access token cookie. */
    static RequestMatcher withoutUser() {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(
                paths.matcher("/auth/**"),
                paths.matcher("/healthz"),
                paths.matcher("/readyz"),
                paths.matcher("/posts/events"),
                paths.matcher("/posts/*/comments/events"),
                paths.matcher("/docs/**"),
                paths.matcher("/error"));
    }

    /**
     * Credentialed CORS for the allowed origins only. A request from any other origin gets no CORS
     * headers, so that the browser refuses to share the response, but is answered: it may come from
     * a proxy in front of the gateway that serves the web app on its own origin, or from no browser
     * at all.
     */
    static CorsFilter corsFilter(List<String> origins) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(
                origins.stream()
                        .map(String::trim)
                        .map(origin -> origin.replaceAll("/+$", ""))
                        .filter(StringUtils::hasText)
                        .toList());
        cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cors.setAllowedHeaders(
                List.of("content-type", CsrfCheckFilter.HEADER, "x-request-id", "last-event-id"));
        cors.setExposedHeaders(List.of("x-request-id", "retry-after"));
        cors.setMaxAge(Duration.ofMinutes(10));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        CorsFilter filter = new CorsFilter(source);
        filter.setCorsProcessor(new SharingCorsProcessor());
        return filter;
    }

    /**
     * Refuses only the preflights of other origins: their other requests are answered without CORS
     * headers.
     */
    static final class SharingCorsProcessor extends DefaultCorsProcessor {

        @Override
        protected boolean handleInternal(
                ServerHttpRequest request,
                ServerHttpResponse response,
                CorsConfiguration config,
                boolean preFlightRequest)
                throws java.io.IOException {
            String origin = request.getHeaders().getOrigin();
            if (!preFlightRequest && config.checkOrigin(origin) == null) {
                return true;
            }
            return super.handleInternal(request, response, config, preFlightRequest);
        }
    }
}
