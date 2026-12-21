package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.auth.RateLimit;
import com.benjsicam.blog.gateway.auth.RateLimiter;
import com.benjsicam.blog.gateway.testing.Api;
import com.benjsicam.blog.gateway.testing.E2eTestBase;
import com.benjsicam.blog.gateway.testing.Tokens;
import io.grpc.Status;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** Accounts and sessions: signup, login, refresh, logout, and the rate limits on them. */
class AuthE2eIT extends E2eTestBase {

    private static final String JANE = "jane@example.com";

    private Api.Response refresh(Api client) {
        return client.post("/auth/refresh", null);
    }

    private static void expectClearedCookies(Api.Response response) {
        assertThat(response.setCookies()).hasSize(2);
        assertThat(response.setCookie("access-token"))
                .startsWith("access-token=; Path=/; Max-Age=0;");
        assertThat(response.setCookie("refresh-token"))
                .startsWith("refresh-token=; Path=/; Max-Age=0;");
    }

    @Nested
    class Sessions {

        @Test
        void signsUpLogsInReadsTheProfileAndLogsOut() {
            Api.Response created = signup(api, JANE, PASSWORD);

            assertThat(created.status()).isEqualTo(201);
            JsonNode user = created.json();
            assertThat(user.propertyNames())
                    .containsExactly(
                            "id", "name", "email", "age", "createdAt", "updatedAt", "version");
            assertThat(user.path("name").asString()).isEqualTo("Jane");
            assertThat(user.path("email").asString()).isEqualTo(JANE);
            assertThat(user.path("age").asInt()).isEqualTo(30);
            assertThat(user.path("version").asInt()).isZero();

            Api.Response login = login(api, JANE, PASSWORD);

            assertThat(login.status()).isEqualTo(200);
            assertThat(login.json()).isEqualTo(user);
            // Not readable by scripts, never sent cross-site, and (see the production tests) HTTPS
            // only in production
            assertThat(login.setCookie("access-token"))
                    .matches(
                            "^access-token=[\\w.-]+; Path=/; Max-Age=1800; Expires=[^;]+ GMT; HttpOnly; SameSite=Strict$");
            assertThat(login.setCookie("refresh-token"))
                    .matches(
                            "^refresh-token=[\\w.-]+; Path=/; Max-Age=172800; Expires=[^;]+ GMT; HttpOnly; SameSite=Strict$");
            assertThat(users.table.rows().getFirst().path("password").asString())
                    .isNotEqualTo(PASSWORD);

            Api.Response me = api.get("/me");

            assertThat(me.json()).isEqualTo(user);
            // The password hash never leaves the gateway
            assertThat(me.json().has("password")).isFalse();

            Api.Response logout = api.post("/auth/logout", null);

            assertThat(logout.status()).isEqualTo(204);
            assertThat(logout.setCookie("access-token"))
                    .matches(
                            "^access-token=; Path=/; Max-Age=0; Expires=[^;]+ GMT; HttpOnly; SameSite=Strict$");
            assertThat(logout.setCookie("refresh-token"))
                    .matches(
                            "^refresh-token=; Path=/; Max-Age=0; Expires=[^;]+ GMT; HttpOnly; SameSite=Strict$");
        }

        @Test
        void keepsASessionForTwoDaysWithoutAVisitAndAnAccessTokenForHalfAnHour() {
            signupAndLogin(JANE);

            for (Map.Entry<String, Integer> expected :
                    Map.of("access-token", 1800, "refresh-token", 172800).entrySet()) {
                JsonNode claims = Tokens.claims(api.cookies().get(expected.getKey()));
                assertThat(claims.path("exp").asLong() - claims.path("iat").asLong())
                        .isEqualTo(expected.getValue().longValue());
            }
        }

        @Test
        void refreshesTokensWithTheRefreshCookieWhichThenGivesANewRefreshToken() {
            JsonNode user = signupAndLogin(JANE);

            Api.Response first = refresh(api);

            assertThat(first.json().path("id")).isEqualTo(user.path("id"));
            assertThat(first.setCookies()).hasSize(2);
            String firstCookies = api.cookieHeader();

            Api.Response second = refresh(api);

            assertThat(second.json().path("id")).isEqualTo(user.path("id"));
            assertThat(api.cookieHeader()).isNotEqualTo(firstCookies);
        }

        @Test
        void takesARefreshTokenOnceAndRevokesItsSessionWhenItComesBack() {
            signupAndLogin(JANE);
            Api stolen = api.copy();

            assertThat(refresh(api).status()).isEqualTo(200);

            // The old token again: whoever holds it, the session is revoked and its cookies cleared
            Api.Response replay = refresh(stolen);

            expectUnauthorized(replay);
            expectClearedCookies(replay);

            // So the token it had been replaced with no longer works either
            expectUnauthorized(refresh(api));
        }

        @Test
        void revokesTheRefreshTokenAtLogoutAndOnlyThatSession() {
            signupAndLogin(JANE);
            Api other = browser();
            login(other, JANE, PASSWORD);
            Api copy = api.copy();

            api.post("/auth/logout", null);

            Api.Response replay = refresh(copy);

            expectUnauthorized(replay);
            expectClearedCookies(replay);
            assertThat(refresh(other).status()).isEqualTo(200);
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "refresh-token=not-a-token"})
        void logsOutWithoutAValidRefreshToken(String cookie) {
            Api.Request request = api.request("POST", "/auth/logout");
            if (!cookie.isEmpty()) {
                request.header("cookie", cookie);
            }

            Api.Response response = request.send();

            assertThat(response.status()).isEqualTo(204);
            expectClearedCookies(response);
        }

        @Test
        void signsOutEveryOtherSessionWhenThePasswordChangesButNotTheOneThatChangedIt() {
            expectOtherSessionsSignedOut(
                    "/me/password",
                    Map.of(
                            "currentPassword", PASSWORD,
                            "newPassword", "new password 1",
                            "confirmPassword", "new password 1"),
                    JANE,
                    "new password 1");
        }

        @Test
        void signsOutEveryOtherSessionWhenTheEmailChangesButNotTheOneThatChangedIt() {
            expectOtherSessionsSignedOut(
                    "/me/email",
                    Map.of("email", "janet@example.com", "currentPassword", PASSWORD),
                    "janet@example.com",
                    PASSWORD);
        }

        private void expectOtherSessionsSignedOut(
                String path, Map<String, String> body, String email, String password) {
            Api other = browser();
            signupAndLogin(other, JANE);
            login(api, JANE, PASSWORD);
            Api before = api.copy();

            Api.Response changed = api.put(path, body);

            assertThat(changed.status()).as(changed.text()).isEqualTo(200);
            assertThat(changed.setCookies()).hasSize(2);

            // The other device, and the tokens this one had before: access and refresh alike
            for (Api client : List.of(other, before)) {
                expectUnauthorized(client.copy().get("/me"));
                expectUnauthorized(refresh(client.copy()));
            }

            // This device carries on with the tokens it was given
            assertThat(api.get("/me").status()).isEqualTo(200);
            assertThat(refresh(api).status()).isEqualTo(200);

            // And so does a new login, with the new credentials
            Api relogin = browser();
            assertThat(login(relogin, email, password).status()).isEqualTo(200);
            assertThat(relogin.get("/me").status()).isEqualTo(200);
        }

        @Test
        void keepsNoEmailOrOtherPersonalDataInTheTokens() {
            signupAndLogin(JANE);

            assertThat(api.cookies()).containsOnlyKeys("access-token", "refresh-token");
            for (String token : api.cookies().values()) {
                JsonNode claims = Tokens.claims(token);
                assertThat(claims.toString()).doesNotContain(JANE);
                assertThat(claims.propertyNames()).doesNotContain("email", "name");
            }
        }

        @Test
        void acceptsTokensIssuedBeforeTokenVersionsExisted() {
            JsonNode user = signupAndLogin(JANE);
            String id = user.path("id").asString();
            String accessToken = Tokens.sign(ACCESS_SECRET, id, Map.of("user", id));
            String refreshToken =
                    Tokens.sign(
                            REFRESH_SECRET,
                            id,
                            Map.of("user", JANE, "fam", "legacy", "jti", "legacy-token"));
            redis.opsForValue()
                    .set("gateway:refresh:legacy", "legacy-token", Duration.ofMinutes(1));

            Api.Response me =
                    browser()
                            .request("GET", "/me")
                            .header("cookie", "access-token=" + accessToken)
                            .send();
            Api.Response refreshed =
                    browser()
                            .request("POST", "/auth/refresh")
                            .header("cookie", "refresh-token=" + refreshToken)
                            .send();

            assertThat(me.json().path("id").asString()).isEqualTo(id);
            assertThat(refreshed.status()).isEqualTo(200);
        }

        @Test
        void refusesARefreshTokenWithoutASession() {
            JsonNode user = signupAndLogin(JANE);
            String legacy =
                    Tokens.sign(REFRESH_SECRET, user.path("id").asString(), Map.of("user", JANE));

            expectUnauthorized(
                    browser()
                            .request("POST", "/auth/refresh")
                            .header("cookie", "refresh-token=" + legacy)
                            .send());
        }

        @Test
        void refusesATokenSignedWithAnotherSecret() {
            JsonNode user = signupAndLogin(JANE);
            String id = user.path("id").asString();
            String forged =
                    Tokens.sign(
                            "another-secret-that-is-long-enough-0123456789",
                            id,
                            Map.of("user", id));

            expectUnauthorized(
                    browser()
                            .request("GET", "/me")
                            .header("cookie", "access-token=" + forged)
                            .send());
        }

        @Test
        void refusesARefreshTokenAsAnAccessToken() {
            signupAndLogin(JANE);

            expectUnauthorized(
                    browser()
                            .request("GET", "/me")
                            .header("cookie", "access-token=" + api.cookies().get("refresh-token"))
                            .send());
        }

        @Test
        void refusesTheTokensOfADeletedAccount() {
            signupAndLogin(JANE);
            Api copy = api.copy();

            assertThat(api.delete("/me").status()).isEqualTo(204);

            for (Api.Response response : List.of(copy.copy().get("/me"), refresh(copy.copy()))) {
                expectUnauthorized(response);
                assertThat(response.setCookies()).isEmpty();
            }
        }

        @ParameterizedTest
        @CsvSource({"GET,/me", "GET,/users", "GET,/me/posts", "POST,/posts", "POST,/comments"})
        void rejectsAnonymousCalls(String method, String path) {
            expectUnauthorized(api.request(method, path).send());
        }

        @Test
        void rejectsAnAnonymousDelete() {
            expectUnauthorized(api.delete("/posts/" + UUID.randomUUID()));
        }
    }

    @Nested
    class Signup {

        @Test
        void rejectsADuplicateEmail() {
            signupAndLogin(JANE);

            expectError(
                    signup(api, JANE, "another password"), 400, "BAD_USER_INPUT", "Email taken");
        }

        @Test
        void rejectsTheSecondOfTwoSignupsThatRacedForOneEmail() {
            // As if both had found the email free: the users service's unique index refuses the
            // second
            users.hooks.failOnce(
                    "create", Status.ALREADY_EXISTS.withDescription("Record already exists."));

            expectError(signup(api, JANE, PASSWORD), 400, "BAD_USER_INPUT", "Email taken");
        }

        @Test
        void refusesAnInvalidEmail() {
            expectRefused(
                    Map.of("name", "Jane", "email", "jane", "password", PASSWORD),
                    "email must be a well-formed email address");
        }

        @Test
        void refusesANegativeAge() {
            expectRefused(
                    Map.of("name", "Jane", "email", JANE, "password", PASSWORD, "age", -1),
                    "age must be greater than or equal to 0");
        }

        @Test
        void refusesNoName() {
            expectRefused(Map.of("email", JANE, "password", PASSWORD), "name must not be empty");
        }

        @Test
        void refusesAFieldAccountsDoNotHave() {
            expectRefused(
                    Map.of("name", "Jane", "email", JANE, "password", PASSWORD, "admin", true),
                    "property admin should not exist");
        }

        @Test
        void refusesAnAgeThatIsNotANumber() {
            expectRefused(
                    Map.of("name", "Jane", "email", JANE, "password", PASSWORD, "age", "30"),
                    "age must be an integer");
        }

        private void expectRefused(Map<String, Object> body, String message) {
            expectError(api.post("/auth/signup", body), 400, "BAD_REQUEST", List.of(message));
            assertThat(users.table.rows()).isEmpty();
        }

        @Test
        void refusesAPasswordUnder8Characters() {
            expectError(
                    signup(api, JANE, "short"),
                    400,
                    "BAD_USER_INPUT",
                    "Password must be at least 8 characters.");
        }

        @Test
        void refusesAPasswordOver72Bytes() {
            expectError(signup(api, JANE, "é".repeat(40)), 400, "BAD_USER_INPUT");
        }

        @ParameterizedTest
        @CsvSource({"nobody@example.com,whatever password", "jane@example.com,wrong password"})
        void rejectsALoginWithoutTellingWhatWasWrong(String email, String password) {
            signupAndLogin(JANE);

            Api.Response response = login(browser(), email, password);

            expectError(response, 400, "BAD_USER_INPUT", "Unable to login");
            assertThat(response.setCookies()).isEmpty();
        }
    }

    @Nested
    class RateLimits {

        private Api.Response loginFrom(String email, String password, String address) {
            return browser()
                    .request("POST", "/auth/login")
                    .header("x-forwarded-for", address)
                    .json(Map.of("email", email, "password", password))
                    .send();
        }

        private void expectLimited(Api.Response response) {
            assertThat(response.status()).isEqualTo(429);
            assertThat(Integer.parseInt(response.header("retry-after"))).isPositive();
            assertThat(response.text())
                    .isEqualTo(
                            "{\"statusCode\":429,\"code\":\"TOO_MANY_REQUESTS\",\"message\":\"Too many attempts."
                                    + " Try again later.\"}");
            assertThat(response.setCookies()).isEmpty();
        }

        private String key(RateLimit limit, String subject) {
            return "gateway:ratelimit:" + limit.key() + ":" + subject;
        }

        @ParameterizedTest
        @ValueSource(strings = {JANE, "nobody@example.com"})
        void limitsFailedLoginsOnAnAccountAlikeFromOneAddress(String email) {
            signupAndLogin(JANE);

            for (int attempt = 0;
                    attempt < RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.limit();
                    attempt++) {
                assertThat(
                                loginFrom(email, "wrong password", "10.0.0.1")
                                        .json()
                                        .path("message")
                                        .asString())
                        .isEqualTo("Unable to login");
            }

            // Even with the right password, and in another case
            expectLimited(loginFrom(email.toUpperCase(), PASSWORD, "10.0.0.1"));

            // Someone else's wrong passwords do not lock the owner out
            assertThat(loginFrom(email, PASSWORD, "10.0.0.2").status())
                    .isEqualTo(email.equals(JANE) ? 200 : 400);
        }

        @Test
        void limitsFailedLoginsOnAnAccountFromEveryAddressTogetherAtAHigherLimit() {
            signupAndLogin(JANE);
            RateLimit limit = RateLimit.LOGIN_FAILURES_PER_ACCOUNT;
            redis.opsForValue()
                    .set(
                            key(limit, RateLimiter.accountKey(JANE)),
                            String.valueOf(limit.limit() - 1),
                            limit.window());

            assertThat(
                            loginFrom(JANE, "wrong password", "10.0.3.1")
                                    .json()
                                    .path("message")
                                    .asString())
                    .isEqualTo("Unable to login");

            expectLimited(loginFrom(JANE, PASSWORD, "10.0.3.2"));
        }

        @Test
        void doesNotCountLoginsThatWorkAgainstTheAccount() {
            signupAndLogin(JANE);

            for (int attempt = 0;
                    attempt <= RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.limit();
                    attempt++) {
                assertThat(loginFrom(JANE, PASSWORD, "10.0.4.1").status()).isEqualTo(200);
            }

            assertThat(
                            loginFrom(JANE, "wrong password", "10.0.4.1")
                                    .json()
                                    .path("message")
                                    .asString())
                    .isEqualTo("Unable to login");
        }

        @Test
        void doesNotLetParallelWrongPasswordsFromOneAddressPassTheLimitTogether() {
            signupAndLogin(JANE);
            int limit = RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.limit();

            List<Api.Response> attempts =
                    parallel(limit + 5, i -> loginFrom(JANE, "wrong password", "10.0.8.1"));

            assertThat(attempts.stream().filter(response -> response.status() != 429))
                    .hasSize(limit);
            attempts.stream()
                    .filter(response -> response.status() == 429)
                    .forEach(this::expectLimited);
            assertThat(
                            redis.opsForValue()
                                    .get(
                                            key(
                                                    RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP,
                                                    RateLimiter.accountKey(JANE) + ":10.0.8.1")))
                    .isEqualTo(String.valueOf(limit));
        }

        @Test
        void doesNotLetParallelWrongPasswordsFromManyAddressesPassTheAccountLimitTogether() {
            signupAndLogin(JANE);
            RateLimit limit = RateLimit.LOGIN_FAILURES_PER_ACCOUNT;
            String key = key(limit, RateLimiter.accountKey(JANE));
            redis.opsForValue().set(key, String.valueOf(limit.limit() - 3), limit.window());

            List<Api.Response> attempts =
                    parallel(10, i -> loginFrom(JANE, "wrong password", "10.0.7." + (i + 1)));

            assertThat(attempts.stream().filter(response -> response.status() != 429)).hasSize(3);
            assertThat(redis.opsForValue().get(key)).isEqualTo(String.valueOf(limit.limit()));
        }

        private List<Api.Response> parallel(
                int count, java.util.function.IntFunction<Api.Response> call) {
            List<CompletableFuture<Api.Response>> futures = new ArrayList<>();
            IntStream.range(0, count)
                    .forEach(i -> futures.add(CompletableFuture.supplyAsync(() -> call.apply(i))));
            return futures.stream().map(CompletableFuture::join).toList();
        }

        @Test
        void doesNotCountALoginThatAServiceErrorEndedAgainstTheAccount() {
            users.hooks.fail(
                    "findFirst", Status.UNAVAILABLE.withDescription("No connection established"));

            assertThat(loginFrom(JANE, "wrong password", "10.0.8.2").status()).isEqualTo(500);

            assertThat(
                            redis.opsForValue()
                                    .get(
                                            key(
                                                    RateLimit.LOGIN_FAILURES_PER_ACCOUNT,
                                                    RateLimiter.accountKey(JANE))))
                    .isEqualTo("0");
            assertThat(
                            redis.opsForValue()
                                    .get(
                                            key(
                                                    RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP,
                                                    RateLimiter.accountKey(JANE) + ":10.0.8.2")))
                    .isEqualTo("0");
        }

        @Test
        void clearsTheFailedAttemptsOfAnAccountWhenItLogsIn() {
            signupAndLogin(JANE);

            for (int round = 0; round < 2; round++) {
                for (int attempt = 0;
                        attempt < RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.limit() - 1;
                        attempt++) {
                    loginFrom(JANE, "wrong password", "10.0.9.9");
                }
                assertThat(loginFrom(JANE, PASSWORD, "10.0.9.9").status()).isEqualTo(200);
            }

            assertThat(
                            redis.opsForValue()
                                    .get(
                                            key(
                                                    RateLimit.LOGIN_FAILURES_PER_ACCOUNT,
                                                    RateLimiter.accountKey(JANE))))
                    .isNull();
        }

        @Test
        void limitsLoginAttemptsPerClientAddress() {
            RateLimit limit = RateLimit.LOGIN_PER_IP;
            redis.opsForValue()
                    .set(key(limit, "10.0.2.1"), String.valueOf(limit.limit() - 1), limit.window());

            assertThat(
                            loginFrom("user@example.com", "wrong password", "10.0.2.1")
                                    .json()
                                    .path("message")
                                    .asString())
                    .isEqualTo("Unable to login");

            expectLimited(loginFrom("another@example.com", "wrong password", "10.0.2.1"));

            assertThat(
                            loginFrom("another@example.com", "wrong password", "10.0.2.2")
                                    .json()
                                    .path("message")
                                    .asString())
                    .isEqualTo("Unable to login");
        }

        @Test
        void limitsSignupsPerClientAddress() {
            int limit = RateLimit.SIGNUP_PER_IP.limit();
            for (int n = 0; n < limit; n++) {
                assertThat(signupFrom("jane" + n + "@example.com").status()).isEqualTo(201);
            }

            expectLimited(signupFrom("jane100@example.com"));
            assertThat(users.table.rows()).hasSize(limit);
        }

        private Api.Response signupFrom(String email) {
            return browser()
                    .request("POST", "/auth/signup")
                    .header("x-forwarded-for", "10.0.3.1")
                    .json(Map.of("name", "Jane", "email", email, "password", PASSWORD))
                    .send();
        }

        @Test
        void limitsTokenRefreshesPerClientAddress() {
            signupAndLogin(JANE);
            RateLimit limit = RateLimit.REFRESH_PER_IP;
            redis.opsForValue()
                    .set(key(limit, "10.0.4.1"), String.valueOf(limit.limit()), limit.window());

            expectLimited(
                    api.request("POST", "/auth/refresh")
                            .header("x-forwarded-for", "10.0.4.1")
                            .send());
        }

        @Test
        void limitsCurrentPasswordChecksPerAccountAcrossTheEmailAndPasswordChanges() {
            signupAndLogin(JANE);
            int half = RateLimit.PASSWORD_CHECK_PER_ACCOUNT.limit() / 2;
            Map<String, String> passwordChange =
                    Map.of(
                            "currentPassword",
                            "wrong",
                            "newPassword",
                            "new password 1",
                            "confirmPassword",
                            "new password 1");

            for (int attempt = 0; attempt < half; attempt++) {
                api.request("PUT", "/me/email")
                        .header("x-forwarded-for", "10.0.6." + attempt)
                        .json(Map.of("email", "new@example.com", "currentPassword", "wrong"))
                        .send();
                api.request("PUT", "/me/password")
                        .header("x-forwarded-for", "10.0.7." + attempt)
                        .json(passwordChange)
                        .send();
            }

            // Even with the right password
            expectLimited(
                    api.put(
                            "/me/password",
                            Map.of(
                                    "currentPassword",
                                    PASSWORD,
                                    "newPassword",
                                    "new password 1",
                                    "confirmPassword",
                                    "new password 1")));
        }

        @Test
        void countsTheAddressTheTrustedProxyForwarded() {
            loginFrom(JANE, "wrong password", "203.0.113.7, 10.0.5.1");

            assertThat(redis.opsForValue().get(key(RateLimit.LOGIN_PER_IP, "10.0.5.1")))
                    .isEqualTo("1");
        }
    }
}
