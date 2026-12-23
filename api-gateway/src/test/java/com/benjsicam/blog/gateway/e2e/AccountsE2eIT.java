package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.auth.RateLimit;
import com.benjsicam.blog.gateway.testing.Api;
import com.benjsicam.blog.gateway.testing.E2eTestBase;
import com.benjsicam.blog.proto.commons.Query;
import com.benjsicam.blog.proto.mailer.SendMailInput;
import com.benjsicam.blog.proto.user.UpdateUserInput;
import io.grpc.Status;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The users, the signed-in user's account, and the mails about it. */
class AccountsE2eIT extends E2eTestBase {

    private static final String JANE = "jane@example.com";
    private static final Map<String, String> NEW_PASSWORD =
            Map.of(
                    "currentPassword",
                    PASSWORD,
                    "newPassword",
                    "new password 1",
                    "confirmPassword",
                    "new password 1");

    private static ObjectNode publicProfile(JsonNode user) {
        ObjectNode profile = (ObjectNode) user.deepCopy();
        profile.remove("email");
        return profile;
    }

    @Nested
    class Users {

        @Test
        void listsUsersWithSearchFiltersOrderAndPagination() {
            JsonNode user = signupAndLogin(JANE);
            String id = user.path("id").asString();
            Map<String, Object> where = Map.of("id", Map.of("equals", id));

            Api.Response list =
                    api.request("GET", "/users")
                            .query("q", "JAN")
                            .query("where", where)
                            .query("first", 5)
                            .query("orderBy", List.of(Map.of("createdAt", "desc")))
                            .send();

            assertThat(list.json().path("data").get(0)).isEqualTo(publicProfile(user));
            assertThat(list.json().path("data")).hasSize(1);
            assertThat(list.json().path("pageInfo").toString())
                    .isEqualTo(
                            "{\"startCursor\":\""
                                    + id
                                    + "\",\"endCursor\":\""
                                    + id
                                    + "\",\"hasNextPage\":false,\"hasPreviousPage\":false}");
            Query sent = (Query) users.table.calls("findMany").getFirst().request();
            assertThat(sent.getWhere())
                    .isEqualTo(
                            "{\"AND\":[{\"name\":{\"contains\":\"JAN\",\"mode\":\"insensitive\"}},{\"id\":{\"equals\":\""
                                    + id
                                    + "\"}}]}");
            assertThat(sent.getOrderBy()).isEqualTo("[{\"createdAt\":\"desc\"}]");
            assertThat(sent.getTake()).isEqualTo(5);

            assertThat(
                            api.request("GET", "/users/count")
                                    .query("q", "JAN")
                                    .query("where", where)
                                    .send()
                                    .text())
                    .isEqualTo("{\"count\":1}");
            assertThat(api.get("/users/" + id).json()).isEqualTo(publicProfile(user));
            assertThat(api.get("/users").json().path("data")).hasSize(1);
            assertThat(api.get("/users/count").text()).isEqualTo("{\"count\":1}");
        }

        @Test
        void isNotAWayToFindOutTheEmailsOfTheAccounts() {
            signupAndLogin(JANE);

            expectError(
                    api.request("GET", "/users")
                            .query("where", Map.of("email", Map.of("equals", JANE)))
                            .send(),
                    400,
                    "BAD_REQUEST");
            expectError(
                    api.request("GET", "/users")
                            .query("orderBy", List.of(Map.of("email", "asc")))
                            .send(),
                    400,
                    "BAD_REQUEST");
        }

        @Test
        void pagesBackwardFromACursor() {
            signupAndLogin(JANE);

            api.request("GET", "/users").query("last", 2).query("before", "cursor").send();

            Query sent = (Query) users.table.calls("findMany").getFirst().request();
            assertThat(sent.getTake()).isEqualTo(2);
            assertThat(sent.getBefore()).isEqualTo("cursor");
            assertThat(sent.getWhere()).isEmpty();
        }

        @Test
        void refusesAPageThatGoesBothWays() {
            signupAndLogin(JANE);

            expectError(
                    api.request("GET", "/users").query("first", 2).query("before", "cursor").send(),
                    400,
                    "BAD_USER_INPUT");
            assertThat(users.table.calls("findMany")).isEmpty();
        }

        @Test
        void listsThePostsAndCommentsOfAUser() {
            JsonNode user = signupAndLogin(JANE);
            String id = user.path("id").asString();
            api.post("/posts", Map.of("title", "Hello", "body", "World", "published", true));

            Api.Response found =
                    api.request("GET", "/users/" + id + "/posts").query("q", "hello").send();

            assertThat(found.json().path("data").get(0).path("title").asString())
                    .isEqualTo("Hello");
            assertThat(
                            api.request("GET", "/users/" + id + "/comments")
                                    .query("q", "x")
                                    .send()
                                    .json()
                                    .path("data"))
                    .isEmpty();
            assertThat(api.get("/users/" + id + "/posts").json().path("data")).hasSize(1);
        }

        @Test
        void answersAnUnknownUserWithNotFound() {
            signupAndLogin(JANE);

            expectError(api.get("/users/7d3f1f0e-9a7e-4f39-8a43-5b3b1f6a3c11"), 404, "NOT_FOUND");
        }
    }

    @Nested
    class Account {

        @Test
        void updatesTheProfile() {
            signupAndLogin(JANE);

            JsonNode body = api.patch("/me", Map.of("name", "Janet", "age", 31)).json();

            assertThat(body.path("name").asString()).isEqualTo("Janet");
            assertThat(body.path("age").asInt()).isEqualTo(31);
            assertThat(body.path("version").asInt()).isEqualTo(1);
        }

        @Test
        void clearsTheAgeWithNull() {
            signupAndLogin(JANE);

            JsonNode body = api.patch("/me", "{\"age\":null}").json();

            assertThat(body.path("age").isNull()).isTrue();
            UpdateUserInput sent =
                    (UpdateUserInput) users.table.calls("update").getFirst().request();
            assertThat(sent.getUpdateMask().getPathsList()).containsExactly("age");
            assertThat(sent.getData().hasAge()).isFalse();
        }

        @Test
        void refusesAnEmptyName() {
            signupAndLogin(JANE);

            expectError(api.patch("/me", Map.of("name", "")), 400, "BAD_REQUEST");
        }

        @Test
        void updatesTheEmailAfterCheckingThePassword() {
            signupAndLogin(JANE);

            expectError(
                    api.put(
                            "/me/email",
                            Map.of("email", "new@example.com", "currentPassword", "nope")),
                    400,
                    "BAD_USER_INPUT",
                    "Error updating email. Kindly check the email or password provided");
            expectError(
                    api.put("/me/email", Map.of("email", JANE, "currentPassword", PASSWORD)),
                    400,
                    "BAD_USER_INPUT",
                    "Email taken");

            Api.Response ok =
                    api.put(
                            "/me/email",
                            Map.of("email", "new@example.com", "currentPassword", PASSWORD));

            assertThat(ok.json().path("email").asString()).isEqualTo("new@example.com");
            UpdateUserInput sent =
                    (UpdateUserInput) users.table.calls("update").getFirst().request();
            assertThat(sent.getId()).isEqualTo(ok.json().path("id").asString());
            assertThat(sent.getData().getEmail()).isEqualTo("new@example.com");
            assertThat(sent.getUpdateMask().getPathsList()).containsExactly("email");
        }

        @Test
        void updatesThePasswordAfterCheckingTheCurrentOne() {
            signupAndLogin(JANE);

            expectError(
                    api.put(
                            "/me/password",
                            Map.of(
                                    "currentPassword",
                                    PASSWORD,
                                    "newPassword",
                                    "new password 1",
                                    "confirmPassword",
                                    "other")),
                    400,
                    "BAD_USER_INPUT",
                    "Error updating password. Kindly check your passwords.");
            expectError(
                    api.put(
                            "/me/password",
                            Map.of(
                                    "currentPassword",
                                    "wrong",
                                    "newPassword",
                                    "new password 1",
                                    "confirmPassword",
                                    "new password 1")),
                    400,
                    "BAD_USER_INPUT",
                    "Error updating password. Kindly check your passwords.");

            assertThat(api.put("/me/password", NEW_PASSWORD).json().path("id").isMissingNode())
                    .isFalse();
        }

        @Test
        void checksTheCurrentPasswordAgainstTheHashReadForIt() {
            signupAndLogin(JANE);
            String id = users.table.rows().getFirst().path("id").asString();

            api.put(
                    "/me/password",
                    Map.of(
                            "currentPassword",
                            "wrong",
                            "newPassword",
                            "new password 1",
                            "confirmPassword",
                            "new password 1"));

            Query lookup = (Query) users.table.calls("findFirst").getLast().request();
            assertThat(lookup.getWhere()).isEqualTo("{\"id\":\"" + id + "\"}");
            assertThat(lookup.getSelectList()).containsExactly("password");
        }

        @Test
        void deletesTheAccount() {
            signupAndLogin(JANE);

            assertThat(api.delete("/me").status()).isEqualTo(204);
            assertThat(users.table.rows()).isEmpty();
        }
    }

    @Nested
    class Mails {

        private List<Map<String, Object>> mails() {
            return mailer.sent.stream().map(Mails::describe).toList();
        }

        private static Map<String, Object> describe(SendMailInput mail) {
            return Map.of("template", mail.getTemplate(), "to", mail.getTo(), "data", data(mail));
        }

        private List<Map<String, Object>> waitForMails(int count) {
            awaitMails(count);
            return mails();
        }

        private static Map<String, Object> mail(String template, String to, String data) {
            return Map.of("template", template, "to", to, "data", json(data));
        }

        private void expectNoMailWithinAMoment() {
            Awaitility.await()
                    .during(Duration.ofMillis(200))
                    .atMost(Duration.ofSeconds(1))
                    .until(() -> mailer.sent.isEmpty());
        }

        @Test
        void welcomesANewUser() {
            signup(api, JANE, PASSWORD);

            assertThat(waitForMails(1))
                    .containsExactly(mail("welcome", JANE, "{\"name\":\"Jane\"}"));
        }

        @Test
        void signsUpWhileTheMailerIsDown() {
            mailer.hooks.failOnce(
                    "send", Status.UNAVAILABLE.withDescription("No connection established"));

            assertThat(signup(api, JANE, PASSWORD).status()).isEqualTo(201);
            assertThat(users.table.rows()).hasSize(1);
        }

        @Test
        void doesNotWaitForTheMailToBeSent() {
            mailer.hooks.runOnce("send", () -> sleep(Duration.ofSeconds(3)));
            long start = System.nanoTime();

            assertThat(signup(api, JANE, PASSWORD).status()).isEqualTo(201);
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isLessThan(Duration.ofSeconds(2));
        }

        @Test
        void tellsTheUserWhichPartsOfTheirProfileChanged() {
            signupAndLogin(JANE);
            awaitMails(1);
            mailer.sent.clear();

            api.patch("/me", Map.of("name", "Janet", "age", 31));

            assertThat(waitForMails(1))
                    .containsExactly(
                            mail(
                                    "profile-updated",
                                    JANE,
                                    "{\"name\":\"Janet\",\"changes\":[\"name\",\"age\"]}"));
        }

        @Test
        void listsOnlyTheFieldsWhoseValueChanged() {
            signupAndLogin(JANE);
            awaitMails(1);
            mailer.sent.clear();

            api.patch("/me", Map.of("name", "Jane", "age", 31));

            assertThat(waitForMails(1))
                    .containsExactly(
                            mail(
                                    "profile-updated",
                                    JANE,
                                    "{\"name\":\"Jane\",\"changes\":[\"age\"]}"));
        }

        @Test
        void takesAnAgeSetOnAnAccountWithoutOneAsAChange() {
            api.post("/auth/signup", Map.of("name", "Jane", "email", JANE, "password", PASSWORD));
            login(api, JANE, PASSWORD);
            awaitMails(1);
            mailer.sent.clear();

            api.patch("/me", Map.of());
            api.patch("/me", Map.of("age", 31));

            assertThat(waitForMails(1))
                    .containsExactly(
                            mail(
                                    "profile-updated",
                                    JANE,
                                    "{\"name\":\"Jane\",\"changes\":[\"age\"]}"));
        }

        @Test
        void sendsNothingForAProfileUpdateThatChangesNothing() {
            signupAndLogin(JANE);
            awaitMails(1);
            mailer.sent.clear();

            assertThat(api.patch("/me", Map.of("name", "Jane", "age", 30)).status()).isEqualTo(200);
            expectNoMailWithinAMoment();
        }

        @Test
        void tellsBothTheNewAndThePreviousAddressOfAnEmailChange() {
            signupAndLogin(JANE);
            awaitMails(1);
            mailer.sent.clear();

            api.put("/me/email", Map.of("email", "janet@example.com", "currentPassword", PASSWORD));

            assertThat(waitForMails(2))
                    .containsExactlyInAnyOrder(
                            mail("email-changed", "janet@example.com", "{\"name\":\"Jane\"}"),
                            mail("email-changed-previous", JANE, "{\"name\":\"Jane\"}"));
        }

        @Test
        void tellsTheUserTheirPasswordChanged() {
            signupAndLogin(JANE);
            awaitMails(1);
            mailer.sent.clear();

            api.put("/me/password", NEW_PASSWORD);

            assertThat(waitForMails(1))
                    .containsExactly(mail("password-changed", JANE, "{\"name\":\"Jane\"}"));
        }
    }

    @Nested
    class ForgottenPassword {

        private Api.Response forgot(String email, String address) {
            Api.Request request =
                    browser().request("POST", "/auth/forgot-password").json(Map.of("email", email));
            if (address != null) {
                request.header("x-forwarded-for", address);
            }
            return request.send();
        }

        /** Asks for a reset link, and returns its token. */
        private String forgotPassword() {
            int before = mailer.sent.size();
            Api.Response response = forgot(JANE, null);

            assertThat(response.status()).isEqualTo(202);
            assertThat(response.text()).isEmpty();
            SendMailInput mail = awaitMails(before + 1).get(before);
            String resetUrl = data(mail).path("resetUrl").asString();
            return UriComponentsBuilder.fromUri(URI.create(resetUrl))
                    .build()
                    .getQueryParams()
                    .getFirst("token");
        }

        private Api.Response reset(String token, String newPassword, String confirmPassword) {
            return browser()
                    .post(
                            "/auth/reset-password",
                            Map.of(
                                    "token",
                                    token,
                                    "newPassword",
                                    newPassword,
                                    "confirmPassword",
                                    confirmPassword));
        }

        private Api.Response reset(String token) {
            return reset(token, "brand new password", "brand new password");
        }

        private static final String INVALID_LINK =
                "This password reset link is invalid or has expired.";

        @Test
        void mailsAResetLinkToTheAccount() {
            signupAndLogin(JANE);
            awaitMails(1);
            mailer.sent.clear();

            String token = forgotPassword();

            SendMailInput mail = mailer.sent.getFirst();
            assertThat(mail.getTemplate()).isEqualTo("password-reset");
            assertThat(mail.getTo()).isEqualTo(JANE);
            assertThat(data(mail))
                    .isEqualTo(
                            json(
                                    "{\"name\":\"Jane\",\"resetUrl\":\"https://app.example.com/reset-password?token="
                                            + token
                                            + "\",\"expiresInMinutes\":30}"));
        }

        @Test
        void answersTheSameForAnEmailWithoutAnAccountAndSendsNothing() {
            Api.Response response = forgot("nobody@example.com", null);

            assertThat(response.status()).isEqualTo(202);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> !users.table.calls("findFirst").isEmpty());
            Awaitility.await()
                    .during(Duration.ofMillis(200))
                    .atMost(Duration.ofSeconds(1))
                    .until(() -> mailer.sent.isEmpty());
        }

        @Test
        void answersTheSameWhileTheUsersServiceIsDown() {
            users.hooks.fail("findFirst", Status.UNAVAILABLE);

            assertThat(forgot(JANE, null).status()).isEqualTo(202);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> !users.table.calls("findFirst").isEmpty());
            assertThat(mailer.sent).isEmpty();
        }

        @Test
        void setsANewPasswordWithTheLinkOnceAndSignsOutEverySession() {
            signupAndLogin(JANE);
            String token = forgotPassword();
            mailer.sent.clear();

            assertThat(reset(token).status()).isEqualTo(204);
            assertThat(awaitMails(1).getFirst().getTemplate()).isEqualTo("password-changed");

            expectUnauthorized(api.get("/me"));
            assertThat(login(browser(), JANE, PASSWORD).json().path("message").asString())
                    .isEqualTo("Unable to login");
            assertThat(login(browser(), JANE, "brand new password").status()).isEqualTo(200);
            expectError(
                    reset(token, "another password", "another password"),
                    400,
                    "BAD_USER_INPUT",
                    INVALID_LINK);
        }

        @Test
        void keepsTheLinkUsableWhenThePasswordsDoNotMatch() {
            signupAndLogin(JANE);
            String token = forgotPassword();

            assertThat(
                            reset(token, "brand new password", "brand new pasword")
                                    .json()
                                    .path("message")
                                    .asString())
                    .isEqualTo("Error resetting password. Kindly check your passwords.");
            assertThat(reset(token).status()).isEqualTo(204);
        }

        @Test
        void signsNoOneOutAndKeepsTheLinkForANewPasswordThatIsTooShort() {
            signupAndLogin(JANE);
            String token = forgotPassword();

            expectError(
                    reset(token, "short", "short"),
                    400,
                    "BAD_USER_INPUT",
                    "Password must be at least 8 characters.");
            assertThat(api.get("/me").status()).isEqualTo(200);
            assertThat(reset(token).status()).isEqualTo(204);
        }

        @Test
        void leavesNoSessionToALoginThatCheckedTheOldPasswordWhileTheResetChangedIt() {
            signupAndLogin(JANE);
            String token = forgotPassword();
            Api racing = browser();
            AtomicReference<Api.Response> racingLogin = new AtomicReference<>();
            users.hooks.runOnce("update", () -> racingLogin.set(login(racing, JANE, PASSWORD)));

            assertThat(reset(token).status()).isEqualTo(204);

            assertThat(racingLogin.get().status()).isEqualTo(200);
            assertThat(racing.get("/me").status()).isEqualTo(401);
        }

        @Test
        void keepsTheLinkUsableWhenThePasswordCouldNotBeSaved() {
            signupAndLogin(JANE);
            String token = forgotPassword();
            users.hooks.failOnce(
                    "update", Status.UNAVAILABLE.withDescription("No connection established"));

            assertThat(reset(token).status()).isEqualTo(500);
            assertThat(reset(token).status()).isEqualTo(204);
            assertThat(reset(token).json().path("message").asString()).isEqualTo(INVALID_LINK);
            assertThat(login(browser(), JANE, "brand new password").status()).isEqualTo(200);
        }

        @Test
        void letsTheOwnerLogInAfterAResetThoughSomeoneLockedTheAccountWithWrongPasswords() {
            signupAndLogin(JANE);
            for (int attempt = 0;
                    attempt < RateLimit.LOGIN_FAILURES_PER_ACCOUNT_AND_IP.limit();
                    attempt++) {
                login(browser(), JANE, "wrong password");
            }
            assertThat(login(browser(), JANE, PASSWORD).status()).isEqualTo(429);

            reset(forgotPassword());

            assertThat(login(browser(), JANE, "brand new password").status()).isEqualTo(200);
        }

        @Test
        void refusesAMadeUpToken() {
            signupAndLogin(JANE);

            assertThat(reset("made-up").json().path("message").asString()).isEqualTo(INVALID_LINK);
        }

        @Test
        void refusesTheTokenOfAnEarlierLink() {
            signupAndLogin(JANE);
            String earlier = forgotPassword();
            forgotPassword();

            assertThat(reset(earlier).json().path("message").asString()).isEqualTo(INVALID_LINK);
        }

        @Test
        void refusesALinkOfADeletedAccount() {
            signupAndLogin(JANE);
            String token = forgotPassword();
            users.table.rows().clear();

            assertThat(reset(token).json().path("message").asString()).isEqualTo(INVALID_LINK);
        }

        @Test
        void refusesALinkSentBeforeThePasswordChanged() {
            signupAndLogin(JANE);
            String token = forgotPassword();

            api.put("/me/password", NEW_PASSWORD);

            assertThat(reset(token).json().path("message").asString()).isEqualTo(INVALID_LINK);
        }

        @Test
        void limitsResetRequestsPerAccountKnownOrNot() {
            signupAndLogin(JANE);
            for (int attempt = 0;
                    attempt < RateLimit.FORGOT_PASSWORD_PER_ACCOUNT.limit();
                    attempt++) {
                assertThat(forgot(JANE, "10.0.0." + attempt).status()).isEqualTo(202);
            }

            expectError(forgot("JANE@example.com", "10.0.1.1"), 429, "TOO_MANY_REQUESTS");
        }

        @Test
        void limitsResetsPerClientAddress() {
            for (int attempt = 0; attempt < RateLimit.RESET_PASSWORD_PER_IP.limit(); attempt++) {
                reset("made-up");
            }

            assertThat(reset("made-up").status()).isEqualTo(429);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
