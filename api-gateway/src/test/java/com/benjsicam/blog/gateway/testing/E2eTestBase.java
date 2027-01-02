package com.benjsicam.blog.gateway.testing;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.FakeBackends.FakeComments;
import com.benjsicam.blog.gateway.testing.FakeBackends.FakeHealth;
import com.benjsicam.blog.gateway.testing.FakeBackends.FakeMailer;
import com.benjsicam.blog.gateway.testing.FakeBackends.FakePosts;
import com.benjsicam.blog.gateway.testing.FakeBackends.FakeSearch;
import com.benjsicam.blog.gateway.testing.FakeBackends.FakeUsers;
import com.benjsicam.blog.proto.mailer.SendMailInput;
import com.redis.testcontainers.RedisContainer;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The whole gateway over HTTP on a random port, with in-memory fakes of the microservices and a
 * real Redis (in a container): sessions, rate limits and the live events go through it as in
 * production.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "JWT_ACCESSTOKEN_SECRET=" + E2eTestBase.ACCESS_SECRET,
            "JWT_REFRESHTOKEN_SECRET=" + E2eTestBase.REFRESH_SECRET,
            "CORS_ORIGINS=" + E2eTestBase.ALLOWED_ORIGIN + ", https://admin.example.com/",
            "TRUST_PROXY=127.0.0.1",
            "PASSWORD_RESET_URL=https://app.example.com/reset-password",
            "DEPLOYMENT_ENVIRONMENT=test"
        })
@AutoConfigureTestGrpcTransport
@Import({FakeBackends.class, E2eTestBase.Containers.class})
public abstract class E2eTestBase {

    public static final String ACCESS_SECRET = "access-secret-of-the-end-to-end-tests-0123456789";
    public static final String REFRESH_SECRET = "refresh-secret-of-the-end-to-end-tests-0123456789";
    public static final String ALLOWED_ORIGIN = "https://app.example.com";
    public static final String PASSWORD = "correct horse battery";

    @TestConfiguration(proxyBeanMethods = false)
    public static class Containers {

        @Bean
        @ServiceConnection
        RedisContainer redis() {
            return new RedisContainer("redis:8.12-alpine");
        }
    }

    @LocalServerPort protected int port;

    @Autowired protected FakeUsers users;

    @Autowired protected FakePosts posts;

    @Autowired protected FakeComments comments;

    @Autowired protected FakeMailer mailer;

    @Autowired protected FakeSearch search;

    @Autowired protected FakeHealth health;

    @Autowired protected StringRedisTemplate redis;

    /** A browser, with its own cookies. */
    protected Api api;

    /** When the rows that a test seeds were created. */
    protected final String now = Instant.now().toString();

    @BeforeEach
    void resetBackends() {
        redis.execute(
                connection -> {
                    connection.serverCommands().flushAll();
                    return null;
                },
                true);
        users.reset();
        posts.reset();
        comments.reset();
        mailer.reset();
        search.reset();
        health.reset();
        api = new Api(port);
    }

    /** Another browser, without cookies. */
    protected Api browser() {
        return new Api(port);
    }

    protected Api.Response signup(Api client, String email, String password) {
        return client.post(
                "/auth/signup",
                Map.of("name", "Jane", "email", email, "password", password, "age", 30));
    }

    protected Api.Response login(Api client, String email, String password) {
        return client.post("/auth/login", Map.of("email", email, "password", password));
    }

    /** Signs up and logs in on a browser: the user as the API answers it. */
    protected JsonNode signupAndLogin(Api client, String email) {
        assertThat(signup(client, email, PASSWORD).status()).isEqualTo(201);
        Api.Response login = login(client, email, PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        return login.json();
    }

    protected JsonNode signupAndLogin(String email) {
        return signupAndLogin(api, email);
    }

    protected static void expectError(Api.Response response, int status, String code) {
        assertThat(response.status()).as(response.text()).isEqualTo(status);
        assertThat(response.json().path("statusCode").asInt()).isEqualTo(status);
        assertThat(response.json().path("code").asString()).isEqualTo(code);
    }

    protected static void expectError(
            Api.Response response, int status, String code, String message) {
        expectError(response, status, code);
        assertThat(response.json().path("message").asString()).isEqualTo(message);
    }

    protected static void expectError(
            Api.Response response, int status, String code, List<String> messages) {
        expectError(response, status, code);
        assertThat(response.json().path("message").valueStream().map(JsonNode::asString).toList())
                .isEqualTo(messages);
    }

    protected static void expectUnauthorized(Api.Response response) {
        expectError(response, 401, "UNAUTHENTICATED", "Unauthorized");
    }

    /** The mails sent so far (sent in the background), with their data decoded. */
    protected List<SendMailInput> awaitMails(int count) {
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> mailer.sent.size() >= count);
        return List.copyOf(mailer.sent);
    }

    protected static JsonNode data(SendMailInput mail) {
        return Api.JSON.readTree(mail.getData().toStringUtf8());
    }

    protected static JsonNode json(String text) {
        return Api.JSON.readTree(text);
    }

    /** Adds a row to a fake microservice's table, created {@link #now} unless it says otherwise. */
    protected void seed(FakeTable<?> table, Map<String, ?> row) {
        Map<String, Object> fields = new LinkedHashMap<>(row);
        fields.putIfAbsent("createdAt", now);
        fields.putIfAbsent("updatedAt", now);
        fields.putIfAbsent("version", 0);
        table.insert(fields);
    }

    protected String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }
}
