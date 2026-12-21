package com.benjsicam.blog.mailer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.benjsicam.blog.proto.mailer.MailerServiceGrpc;
import com.benjsicam.blog.proto.mailer.SendMailInput;
import com.google.protobuf.ByteString;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;

@SpringBootTest(
        properties = {
            "SMTP_HOST=127.0.0.1",
            "SMTP_PORT=3025",
            "MAIL_FROM=\"Test Blog\" <blog@example.com>",
            // GreenMail offers STARTTLS with a certificate of its own, which the JVM does not trust
            "spring.mail.properties.mail.smtp.starttls.enable=false"
        })
@AutoConfigureTestGrpcTransport
class MailerGrpcServiceIT {

    @RegisterExtension
    static final GreenMailExtension SMTP = new GreenMailExtension(ServerSetupTest.SMTP);

    @Autowired private GrpcChannelFactory channels;

    private MailerServiceGrpc.MailerServiceBlockingStub mailer;

    @BeforeEach
    void setUp() {
        mailer = MailerServiceGrpc.newBlockingStub(channels.createChannel("mailer"));
    }

    private static SendMailInput.Builder mail(String template, String to, String data) {
        return SendMailInput.newBuilder()
                .setTemplate(template)
                .setTo(to)
                .setData(ByteString.copyFromUtf8(data));
    }

    @Test
    void sendsAMailAsHtmlWithAPlainTextAlternative() throws Exception {
        boolean sent =
                mailer.send(
                                mail(
                                                "password-reset",
                                                "jane@example.com",
                                                """
                                                {"name": "Jane", "resetUrl": "https://blog.example.com/reset?token=abc",
                                                 "expiresInMinutes": 30.0, "subject": "ignored", "extra": 1}
                                                """)
                                        .build())
                        .getIsSent();

        assertThat(sent).isTrue();
        MimeMessage message = SMTP.getReceivedMessages()[0];
        assertThat(message.getSubject()).isEqualTo("Reset your password");
        assertThat(message.getFrom())
                .containsExactly(new InternetAddress("\"Test Blog\" <blog@example.com>"));
        assertThat(message.getAllRecipients())
                .containsExactly(new InternetAddress("jane@example.com"));
        assertThat(part(message, "text/plain"))
                .isEqualTo(
                        """
                        Hi Jane,

                        Someone asked to reset the password of your REST Blog account. If it was you, choose a new \
                        password here:

                        https://blog.example.com/reset?token=abc

                        The link works once, for 30 minutes. If you did not ask for it, ignore this email: your \
                        password stays as it is.
                        """);
        String html = part(message, "text/html");
        assertThat(html)
                .contains("<title>Reset your password</title>")
                .contains("<p>Hi Jane,</p>")
                .contains("href=\"https://blog.example.com/reset?token=abc\"")
                .contains("The link works once, for 30 minutes.")
                .contains(
                        "This is an automatic message from REST Blog. Replies to it are not read.");
    }

    @Test
    void sendsEveryTemplate() throws Exception {
        Map<String, String> data =
                Map.of(
                        "welcome", "{\"name\": \"Jane\"}",
                        "password-changed", "{\"name\": \"Jane\"}",
                        "email-changed", "{\"name\": \"Jane\"}",
                        "email-changed-previous", "{\"name\": \"Jane\"}",
                        "profile-updated", "{\"name\": \"Jane\", \"changes\": [\"name\", \"age\"]}",
                        "new-comment",
                                "{\"postAuthor\": \"Jane\", \"commentAuthor\": \"Bob\", \"post\": \"My post\", \"comment\": \"Nice\"}");

        for (Map.Entry<String, String> template : data.entrySet()) {
            mailer.send(mail(template.getKey(), "jane@example.com", template.getValue()).build());
        }

        MimeMessage[] messages = SMTP.getReceivedMessages();
        assertThat(messages).hasSize(data.size());
        assertThat(List.of(messages))
                .extracting(MimeMessage::getSubject)
                .containsExactlyInAnyOrder(
                        "Welcome to REST Blog",
                        "Your password was changed",
                        "Your email address was changed",
                        "Your email address was changed",
                        "Your profile was updated",
                        "New comment on your post");
        for (MimeMessage message : messages) {
            assertThat(part(message, "text/plain")).startsWith("Hi Jane,\n\n");
            assertThat(part(message, "text/html")).contains("<p>Hi Jane,</p>");
        }
    }

    @Test
    void escapesWhatUsersTypedAndKeepsItOnItsOwnLines() throws Exception {
        mailer.send(
                mail(
                                "new-comment",
                                "jane@example.com",
                                """
                                {"postAuthor": "Jane\\n\\nDoe", "commentAuthor": "<b>Bob</b>", "post": "A \\"post\\"",
                                 "comment": "First line\\n\\nP.S. <script>alert(1)</script>"}
                                """)
                        .build());

        MimeMessage message = SMTP.getReceivedMessages()[0];
        assertThat(part(message, "text/plain"))
                .isEqualTo(
                        """
                        Hi Jane Doe,

                        <b>Bob</b> commented on your post "A "post"":

                        > First line
                        >
                        > P.S. <script>alert(1)</script>
                        """);
        assertThat(part(message, "text/html"))
                .contains(
                        "&lt;b&gt;Bob&lt;/b&gt; commented on your post &quot;A &quot;post&quot;&quot;:")
                .contains("&lt;script&gt;alert(1)&lt;/script&gt;")
                .doesNotContain("<script>");
    }

    @Test
    void refusesMailsThatAreNotValid() {
        assertInvalid(mail("unknown", "jane@example.com", "{}"), "Unknown template.");
        assertInvalid(mail("../welcome", "jane@example.com", "{}"), "Unknown template.");
        for (String to :
                List.of(
                        "jane@example.com, bob@example.com",
                        "Jane <jane@example.com>",
                        "jane@example.com\r\nBcc: bob@example.com",
                        "jane",
                        "a".repeat(250) + "@example.com")) {
            assertInvalid(
                    mail("welcome", to, "{\"name\": \"Jane\"}"),
                    "The recipient must be one email address.");
        }
        assertInvalid(
                mail("welcome", "jane@example.com", "not json"), "The template data is not JSON.");
        assertInvalid(mail("welcome", "jane@example.com", ""), "The template data is not JSON.");
        assertInvalid(
                mail("welcome", "jane@example.com", "{} {}"), "The template data is not JSON.");
        assertInvalid(
                mail("welcome", "jane@example.com", "[]"),
                "The template data must be a JSON object.");
        assertInvalid(
                mail("welcome", "jane@example.com", "null"),
                "The template data must be a JSON object.");
        assertInvalid(
                mail("welcome", "jane@example.com", "{\"name\": \"  \"}"),
                "The template data has no valid name.");
        assertInvalid(
                mail(
                        "password-reset",
                        "jane@example.com",
                        "{\"name\": \"Jane\", \"resetUrl\": \"javascript:alert(1)\", \"expiresInMinutes\": 30}"),
                "The template data has no valid resetUrl.");
        for (String minutes : List.of("0", "1.5", "\"30\"")) {
            assertInvalid(
                    mail(
                            "password-reset",
                            "jane@example.com",
                            "{\"name\": \"Jane\", \"resetUrl\": \"https://a.example\", \"expiresInMinutes\": "
                                    + minutes
                                    + "}"),
                    "The template data has no valid expiresInMinutes.");
        }
        for (String changes : List.of("[]", "[\"\"]", "\"name\"")) {
            assertInvalid(
                    mail(
                            "profile-updated",
                            "jane@example.com",
                            "{\"name\": \"Jane\", \"changes\": " + changes + "}"),
                    "The template data has no valid changes.");
        }
        assertThat(SMTP.getReceivedMessages()).isEmpty();
    }

    @Test
    void isReadyWithoutAskingTheMailServer() {
        HealthGrpc.HealthBlockingStub health =
                HealthGrpc.newBlockingStub(channels.createChannel("health"));

        for (String service : List.of("", "liveness", "mailer.MailerService")) {
            assertThat(
                            health.check(
                                            HealthCheckRequest.newBuilder()
                                                    .setService(service)
                                                    .build())
                                    .getStatus())
                    .isEqualTo(ServingStatus.SERVING);
        }
    }

    private void assertInvalid(SendMailInput.Builder input, String message) {
        assertThatThrownBy(() -> mailer.send(input.build()))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        error -> {
                            assertThat(error.getStatus().getCode())
                                    .isEqualTo(Status.Code.INVALID_ARGUMENT);
                            assertThat(error.getStatus().getDescription()).isEqualTo(message);
                        });
    }

    /** The content of the first part of a type, as text. */
    private static String part(Part part, String type) throws Exception {
        if (part.isMimeType(type)) {
            return ((String) part.getContent()).replace("\r\n", "\n");
        }
        if (part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart child = multipart.getBodyPart(i);
                String content = part(child, type);
                if (content != null) {
                    return content;
                }
            }
        }
        return null;
    }
}
