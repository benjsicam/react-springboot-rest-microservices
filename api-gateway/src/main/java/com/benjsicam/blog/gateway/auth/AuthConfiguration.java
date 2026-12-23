package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.GatewayProperties;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/** The sessions, tokens, cookies and password reset links of the accounts. */
@Configuration(proxyBeanMethods = false)
public class AuthConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    AuthTokens authTokens(GatewayProperties properties, Clock clock) {
        return new AuthTokens(properties.jwt(), clock);
    }

    @Bean
    AuthService authService(
            AuthTokens tokens,
            RefreshSessions refreshSessions,
            TokenVersions tokenVersions,
            Clock clock) {
        return new AuthService(tokens, refreshSessions, tokenVersions, clock);
    }

    @Bean
    AuthCookies authCookies(GatewayProperties properties, Clock clock) {
        return new AuthCookies(properties.secureCookies(), clock);
    }

    @Bean
    PasswordResets passwordResets(StringRedisTemplate redis, GatewayProperties properties) {
        return new PasswordResets(redis, properties.passwordResetUrl());
    }
}
