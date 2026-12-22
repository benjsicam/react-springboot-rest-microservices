package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.Api;
import com.benjsicam.blog.gateway.testing.E2eTestBase;
import io.grpc.Status;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;

/**
 * Probes, API docs, and what every request goes through: CSRF prevention, CORS, limits, request ids
 * and errors.
 */
class HttpE2eIT extends E2eTestBase {

    @Nested
    class Health {

        @Test
        void answersLiveness() {
            Api.Response response = api.get("/healthz");

            assertThat(response.status()).isEqualTo(200);
            assertThat(response.json().path("status").asString()).isEqualTo("ok");
        }

        @Test
        void isReadyWhenEveryBackendIsServing() {
            Api.Response response = api.get("/readyz");

            assertThat(response.status()).isEqualTo(200);
            assertThat(response.text())
                    .isEqualTo(
                            """
                            {"status":"ok","services":{"users":"SERVING","posts":"SERVING","comments":"SERVING","mailer":"SERVING"}}\
                            """);
        }

        @Test
        void isNotReadyWhenABackendIsNotServing() {
            health.status = ServingStatus.NOT_SERVING;

            Api.Response response = api.get("/readyz");

            assertThat(response.status()).isEqualTo(503);
            assertThat(response.json().path("status").asString()).isEqualTo("error");
            assertThat(response.json().path("services").path("users").asString())
                    .isEqualTo("NOT_SERVING");
        }

        @Test
        void countsABackendThatDoesNotAnswerAsUnreachable() {
            health.hooks.fail("check", Status.UNAVAILABLE);

            Api.Response response = api.get("/readyz");

            assertThat(response.status()).isEqualTo(503);
            assertThat(response.json().path("services").path("mailer").asString())
                    .isEqualTo("UNREACHABLE");
        }
    }

    @Nested
    class Docs {

        @Test
        void servesSwaggerUiOnDocs() {
            Api.Response redirect = api.get("/docs");
            String location = redirect.header("location");

            assertThat(redirect.status()).isEqualTo(302);
            Api.Response response = api.get(location.replaceFirst("^https?://[^/]+", ""));

            assertThat(response.status()).isEqualTo(200);
            assertThat(response.header("content-type")).contains("text/html");
            assertThat(response.text()).containsIgnoringCase("swagger");
        }

        @Test
        void servesTheDocumentAsJson() {
            JsonNode document = api.get("/docs/openapi.json").json();

            assertThat(document.path("openapi").asString()).startsWith("3.");
            assertThat(document.path("info").path("title").asString()).isEqualTo("REST Blog API");
            assertThat(document.path("paths").propertyNames())
                    .contains("/auth/login", "/posts", "/posts/{id}/comments/events", "/search");
        }

        @Test
        void servesTheDocumentAsYaml() {
            Api.Response response = api.get("/docs/openapi.yaml");

            assertThat(response.status()).isEqualTo(200);
            assertThat(response.header("content-type")).startsWith("application/vnd.oai.openapi");
            assertThat(response.text()).startsWith("openapi: ").contains("title: REST Blog API");
        }
    }

    @Nested
    class CsrfPrevention {

        private static final String MESSAGE =
                "Requests that change data must be JSON (content-type: application/json)"
                        + " or carry the X-CSRF-Protection header.";

        private void expectRefused(Api.Response response) {
            expectError(response, 403, "FORBIDDEN", MESSAGE);
            assertThat(response.setCookies()).isEmpty();
        }

        @Test
        void refusesAFormPost() {
            expectRefused(
                    api.request("POST", "/auth/logout")
                            .body("application/x-www-form-urlencoded", "a=b")
                            .send());
        }

        @Test
        void refusesAMultipartPost() {
            expectRefused(
                    api.request("POST", "/auth/logout")
                            .body(
                                    "multipart/form-data; boundary=x",
                                    "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\nb\r\n--x--")
                            .send());
        }

        @Test
        void refusesATextPlainPost() {
            expectRefused(
                    api.request("POST", "/auth/login")
                            .body(
                                    "text/plain",
                                    "{\"email\":\"jane@example.com\",\"password\":\""
                                            + PASSWORD
                                            + "\"}")
                            .send());
        }

        @Test
        void refusesAPostWithoutABodyOrTheCsrfHeader() {
            expectRefused(api.request("POST", "/auth/logout").header("content-type", "").send());
        }

        @Test
        void refusesADeleteWithoutTheCsrfHeader() {
            expectRefused(api.request("DELETE", "/me").header("content-type", "text/plain").send());
        }

        @Test
        void answersARequestWithoutABodyThatCarriesTheCsrfHeader() {
            assertThat(
                            api.request("POST", "/auth/logout")
                                    .header(Api.CSRF_HEADER, "1")
                                    .send()
                                    .status())
                    .isEqualTo(204);
        }

        @Test
        void answersAGetWithoutIt() {
            assertThat(api.get("/posts/count").text()).isEqualTo("{\"count\":0}");
        }
    }

    @Nested
    class Cors {

        private Api.Response get(String origin) {
            return api.request("GET", "/posts/count").header("origin", origin).send();
        }

        @Test
        void sharesResponsesWithCredentialsWithAnAllowedOrigin() {
            Api.Response response = get(ALLOWED_ORIGIN);

            assertThat(response.header("access-control-allow-origin")).isEqualTo(ALLOWED_ORIGIN);
            assertThat(response.header("access-control-allow-credentials")).isEqualTo("true");
            assertThat(response.headers().allValues("vary"))
                    .anyMatch(vary -> vary.contains("Origin"));
            assertThat(response.headers().allValues("access-control-expose-headers"))
                    .anyMatch(exposed ->
                            exposed.contains("x-request-id") && exposed.contains("retry-after"));
        }

        @Test
        void answersThePreflightOfAnAllowedOrigin() {
            Api.Response response =
                    api.request("OPTIONS", "/posts")
                            .header("origin", "https://admin.example.com")
                            .header("access-control-request-method", "POST")
                            .header("access-control-request-headers", "content-type")
                            .send();

            assertThat(response.status()).isEqualTo(200);
            assertThat(response.header("access-control-allow-origin"))
                    .isEqualTo("https://admin.example.com");
            assertThat(response.header("access-control-allow-methods"))
                    .isEqualTo("GET,POST,PUT,PATCH,DELETE");
            assertThat(response.header("access-control-allow-headers")).isEqualTo("content-type");
            assertThat(response.header("access-control-max-age")).isEqualTo("600");
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://evil.example", "null"})
        void sharesNothingWithAnotherOrigin(String origin) {
            Api.Response response = get(origin);

            assertThat(response.status()).isEqualTo(200);
            assertThat(response.header("access-control-allow-origin")).isNull();
            assertThat(response.header("access-control-allow-credentials")).isNull();

            Api.Response preflight =
                    api.request("OPTIONS", "/posts")
                            .header("origin", origin)
                            .header("access-control-request-method", "POST")
                            .send();

            assertThat(preflight.header("access-control-allow-origin")).isNull();
        }
    }

    @Nested
    class Hardening {

        @Test
        void sendsSecurityHeaders() {
            Api.Response response = api.get("/posts/count");

            assertThat(response.header("x-content-type-options")).isEqualTo("nosniff");
            assertThat(response.header("x-frame-options")).isEqualTo("SAMEORIGIN");
            assertThat(response.header("strict-transport-security")).contains("max-age=");
            assertThat(response.header("referrer-policy")).isEqualTo("no-referrer");
            assertThat(response.header("cross-origin-opener-policy")).isEqualTo("same-origin");
            // Not in production: Swagger UI needs its inline scripts
            assertThat(response.header("content-security-policy")).isNull();
        }

        @Test
        void refusesABodyOver1MiB() {
            Api.Response response =
                    api.post(
                            "/auth/login",
                            Map.of(
                                    "email",
                                    "jane@example.com",
                                    "password",
                                    "x".repeat(1024 * 1024)));

            expectError(response, 413, "PAYLOAD_TOO_LARGE");
        }

        @Test
        void refusesABodyThatIsNotJson() {
            Api.Response response = api.request("POST", "/auth/login").json("{\"email\":").send();

            expectError(response, 400, "BAD_REQUEST");
        }

        @Test
        void refusesAPageOver100Records() {
            Api.Response response = api.request("GET", "/posts").query("first", 1000).send();

            expectError(
                    response, 400, "BAD_USER_INPUT", "first and last must be between 1 and 100.");
            assertThat(posts.table.calls()).isEmpty();
        }

        @Test
        void refusesAPageSizeThatIsNotANumber() {
            expectRefusedBeforeCallingAService("first", "ten", "first must be an integer");
        }

        @Test
        void refusesWhereThatIsNotJson() {
            expectRefusedBeforeCallingAService(
                    "where", "{\"title\":", "where must be a JSON value.");
        }

        @Test
        void refusesWhereThatIsNotAnObject() {
            expectRefusedBeforeCallingAService("where", "[1]", "where must be an object");
        }

        @Test
        void refusesAFieldThatPostsDoNotHave() {
            expectRefusedBeforeCallingAService(
                    "where",
                    "{\"secret\":{\"equals\":\"x\"}}",
                    "property where.secret should not exist");
        }

        @Test
        void refusesAFilterOfTheWrongType() {
            expectRefusedBeforeCallingAService(
                    "where",
                    "{\"published\":{\"equals\":\"yes\"}}",
                    "where.published.equals must be a boolean");
        }

        @Test
        void refusesAnInvalidSortOrder() {
            expectRefusedBeforeCallingAService(
                    "orderBy",
                    "[{\"title\":\"sideways\"}]",
                    "orderBy.0.title must be one of the following values: asc, desc");
        }

        @Test
        void refusesAnUnknownExpansion() {
            expectRefusedBeforeCallingAService(
                    "expand",
                    "comments",
                    "each value in expand must be one of the following values: author");
        }

        @Test
        void refusesAnUnknownParameter() {
            expectRefusedBeforeCallingAService("limit", "10", "property limit should not exist");
        }

        private void expectRefusedBeforeCallingAService(String name, String value, String message) {
            Api.Response response = api.request("GET", "/posts").query(name, value).send();

            expectError(response, 400, "BAD_REQUEST", List.of(message));
            assertThat(posts.table.calls()).isEmpty();
        }

        @Test
        void refusesAFilterNestedDeeperThan10Levels() {
            String where = "{\"title\":{\"equals\":\"x\"}}";
            for (int level = 0; level < 10; level++) {
                where = "{\"NOT\":[" + where + "]}";
            }

            Api.Response response = api.request("GET", "/posts").query("where", where).send();

            expectError(
                    response,
                    400,
                    "BAD_REQUEST",
                    List.of("where must not nest deeper than 10 levels."));
        }

        @Test
        void refusesAnIdThatIsNotAUuid() {
            expectError(
                    api.get("/posts/not-an-id"),
                    400,
                    "BAD_REQUEST",
                    "Validation failed (uuid is expected)");
        }

        @Test
        void answersAnUnknownPathWithNotFound() {
            expectError(api.get("/nowhere"), 404, "NOT_FOUND", "Route GET:/nowhere not found");
        }

        @Test
        void answersAnUnsupportedMethodWithItsStatus() {
            Api.Response response = api.request("PUT", "/posts/count").json(Map.of()).send();

            expectError(response, 405, "METHOD_NOT_ALLOWED");
        }

        @Test
        void masksUnexpectedErrors() {
            signupAndLogin("jane@example.com");
            users.hooks.fail(
                    "count",
                    Status.INTERNAL.withDescription("connect ECONNREFUSED 10.0.0.12:5432"));

            Api.Response response = api.get("/users/count");

            // The request id, which the logged error carries too, but nothing of the error itself
            assertThat(response.status()).isEqualTo(500);
            assertThat(response.text())
                    .isEqualTo(
                            "{\"statusCode\":500,\"code\":\"INTERNAL_SERVER_ERROR\",\"message\":\"Unexpected"
                                    + " error.\",\"requestId\":\""
                                    + response.header("x-request-id")
                                    + "\"}");
        }

        @Test
        void showsTheClientErrorsOfTheMicroservices() {
            expectError(
                    api.get("/posts/" + UUID.randomUUID()), 404, "NOT_FOUND", "Record not found.");
        }
    }

    @Nested
    class RequestIds {

        @Test
        void answersEveryRequestWithItsIdTakingAUsableIdFromTheClient() {
            Api.Response generated = api.get("/healthz");
            Api.Response given =
                    api.request("GET", "/healthz").header("x-request-id", "edge-1234").send();
            Api.Response unusable =
                    api.request("GET", "/healthz").header("x-request-id", "not usable").send();

            assertThat(generated.header("x-request-id")).matches("^[0-9a-f-]{36}$");
            assertThat(given.header("x-request-id")).isEqualTo("edge-1234");
            assertThat(unusable.header("x-request-id")).matches("^[0-9a-f-]{36}$");
        }

        @Test
        void callsTheMicroservicesWithTheRequestId() {
            signupAndLogin("jane@example.com");
            List<String> seen = new CopyOnWriteArrayList<>();
            users.hooks.runOnce("findUnique", () -> seen.add(MDC.get("requestId")));
            users.hooks.runOnce("count", () -> seen.add(MDC.get("requestId")));

            Api.Response response =
                    api.request("GET", "/users/count").header("x-request-id", "edge-1234").send();

            assertThat(response.header("x-request-id")).isEqualTo("edge-1234");
            // The lookup of the signed-in user, then the count
            assertThat(seen).containsExactly("edge-1234", "edge-1234");
        }

        @Test
        void doesNotAnswerALoginWhileTheUsersServiceIsDownAsAWrongPassword() {
            signup(api, "jane@example.com", PASSWORD);
            users.hooks.fail(
                    "findFirst", Status.UNAVAILABLE.withDescription("No connection established"));

            expectError(
                    login(api, "jane@example.com", PASSWORD),
                    500,
                    "INTERNAL_SERVER_ERROR",
                    "Unexpected error.");
        }

        @Test
        void doesNotAnswerARequestWhileTheUsersServiceIsDownAsUnauthenticated() {
            signupAndLogin("jane@example.com");
            users.hooks.fail("findUnique", Status.UNAVAILABLE);

            expectError(api.get("/users/count"), 500, "INTERNAL_SERVER_ERROR");
        }

        @Test
        void doesNotAnswerATokenRefreshWhileTheUsersServiceIsDownAsUnauthenticated() {
            signupAndLogin("jane@example.com");
            users.hooks.fail("findUnique", Status.UNAVAILABLE);

            expectError(api.post("/auth/refresh", null), 500, "INTERNAL_SERVER_ERROR");
        }
    }
}
