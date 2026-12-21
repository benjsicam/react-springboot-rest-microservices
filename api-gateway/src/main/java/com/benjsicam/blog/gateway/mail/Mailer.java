package com.benjsicam.blog.gateway.mail;

import com.benjsicam.blog.gateway.grpc.GrpcErrors;
import com.benjsicam.blog.proto.mailer.MailerServiceGrpc.MailerServiceBlockingStub;
import com.benjsicam.blog.proto.mailer.SendMailInput;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends mails through mailer-svc, without holding up or failing what the user did: a mail that
 * cannot be sent (the mailer or the SMTP server is down, slow or refuses it) is logged, and the
 * user's action stands.
 */
@Component
public class Mailer {

    /**
     * The mails the gateway sends, each with the data its template reads (see mailer-svc's
     * templates).
     */
    public enum Template {
        WELCOME("welcome"),
        PASSWORD_CHANGED("password-changed"),
        PASSWORD_RESET("password-reset"),
        EMAIL_CHANGED("email-changed"),
        EMAIL_CHANGED_PREVIOUS("email-changed-previous"),
        PROFILE_UPDATED("profile-updated");

        private final String id;

        Template(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    private final MailerServiceBlockingStub mailer;
    private final JsonMapper json;
    private final AsyncTaskExecutor executor;

    public Mailer(
            MailerServiceBlockingStub mailer,
            JsonMapper json,
            @Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor) {
        this.mailer = mailer;
        this.json = json;
        this.executor = executor;
    }

    /**
     * Starts sending a mail and returns at once, with the request's id and trace carried over. The
     * future, which callers need not wait for, completes once the mail is sent or the failure
     * logged; it never fails. Neither the address nor the data is logged: they are personal, and a
     * password reset link in the data would let anyone reading the logs take over the account.
     */
    public CompletableFuture<Void> send(Template template, String to, Map<String, ?> data) {
        return CompletableFuture.runAsync(() -> deliver(template, to, data), executor)
                .exceptionally(error -> null);
    }

    private void deliver(Template template, String to, Map<String, ?> data) {
        try {
            SendMailInput input =
                    SendMailInput.newBuilder()
                            .setTemplate(template.id())
                            .setTo(to)
                            .setData(ByteString.copyFrom(json.writeValueAsBytes(data)))
                            .build();
            mailer.send(input);
            log.atInfo().addKeyValue("template", template.id()).log("Mail sent");
        } catch (RuntimeException e) {
            Status.Code code = GrpcErrors.codeOf(e);
            String message =
                    code == null ? e.getMessage() : Status.fromThrowable(e).getDescription();
            log.atError()
                    .addKeyValue("template", template.id())
                    .addKeyValue("error.code", code == null ? null : code.name())
                    .addKeyValue("error.message", message)
                    .log("Mail not sent");
        }
    }
}
