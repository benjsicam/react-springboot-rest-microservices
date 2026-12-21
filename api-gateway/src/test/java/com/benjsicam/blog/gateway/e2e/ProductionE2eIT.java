package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.Api;
import com.benjsicam.blog.gateway.testing.E2eTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * The gateway as it runs in production: no API docs, a Content-Security-Policy, cookies over HTTPS
 * only.
 */
@ActiveProfiles("production")
@TestPropertySource(properties = "TRUST_PROXY=")
class ProductionE2eIT extends E2eTestBase {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/docs",
                "/docs/openapi.json",
                "/docs/openapi.yaml",
                "/docs/openapi.json.yaml"
            })
    void doesNotServeTheApiDocs(String path) {
        expectError(api.get(path), 404, "NOT_FOUND");
    }

    @Test
    void sendsAContentSecurityPolicy() {
        assertThat(api.get("/healthz").header("content-security-policy"))
                .contains("default-src 'self'");
    }

    @Test
    void sendsTheAuthCookiesOverHttpsOnly() {
        signup(api, "jane@example.com", PASSWORD);

        Api.Response login = login(api, "jane@example.com", PASSWORD);

        assertThat(login.setCookies())
                .satisfiesExactly(
                        cookie ->
                                assertThat(cookie)
                                        .matches(
                                                "^access-token=[\\w.-]+; Path=/; Max-Age=1800; Expires=[^;]+ GMT;"
                                                        + " Secure; HttpOnly; SameSite=Strict$"),
                        cookie ->
                                assertThat(cookie)
                                        .matches(
                                                "^refresh-token=[\\w.-]+; Path=/; Max-Age=172800; Expires=[^;]+ GMT;"
                                                        + " Secure; HttpOnly; SameSite=Strict$"));
    }

    @Test
    void ignoresXForwardedForUnlessTrustProxyTrustsThePeer() {
        api.request("POST", "/auth/login")
                .header("x-forwarded-for", "10.0.0.1")
                .json(Map.of("email", "x@example.com", "password", "whatever password"))
                .send();

        assertThat(redis.opsForValue().get("gateway:ratelimit:loginPerIp:127.0.0.1"))
                .isEqualTo("1");
        assertThat(redis.opsForValue().get("gateway:ratelimit:loginPerIp:10.0.0.1")).isNull();
    }
}
