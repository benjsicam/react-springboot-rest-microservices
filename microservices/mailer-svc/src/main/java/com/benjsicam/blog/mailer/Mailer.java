package com.benjsicam.blog.mailer;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.SenderContext;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Renders a mail and sends it over SMTP, in a client span named {@code smtp send} whose attribute
 * names the template, never the address or the data: they are personal, and the data can hold a
 * password reset link.
 */
@Service
public class Mailer {

    static final String TEMPLATE_ATTRIBUTE = "app.mail.template";

    private final JavaMailSender mailSender;
    private final ITemplateEngine templates;
    private final MailerProperties properties;
    private final ObservationRegistry observations;

    public Mailer(
            JavaMailSender mailSender,
            ITemplateEngine templates,
            MailerProperties properties,
            ObjectProvider<ObservationRegistry> observations) {
        this.mailSender = mailSender;
        this.templates = templates;
        this.properties = properties;
        this.observations = observations.getIfAvailable(() -> ObservationRegistry.NOOP);
    }

    public void send(Mail mail) {
        MimeMessage message = compose(mail);
        Observation.createNotStarted(
                        "smtp.client.sends",
                        () -> new SenderContext<>((carrier, key, value) -> {}),
                        observations)
                .contextualName("smtp send")
                .lowCardinalityKeyValue(TEMPLATE_ATTRIBUTE, mail.template().templateName())
                .observe(() -> {
                    try {
                        mailSender.send(message);
                    } catch (MailException failure) {
                        // Recorded on the span, and logged, without the
                        // addresses the mail server quoted
                        throw new MailDeliveryException(failure, mail.to());
                    }
                });
    }

    /**
     * The mail as a message: its HTML (the Thymeleaf template), with its plain text as the
     * alternative.
     */
    MimeMessage compose(Mail mail) {
        Context context = new Context();
        context.setVariables(mail.context());
        context.setVariable("subject", mail.template().subject());
        String html = templates.process("mail/" + mail.template().templateName(), context);
        String text = mail.template().text(mail.context());

        MimeMessage message = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper =
                    new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(properties.from());
            helper.setTo(mail.to());
            helper.setSubject(mail.template().subject());
            helper.setText(text, html);
        } catch (MessagingException failure) {
            throw new MailDeliveryException(failure, mail.to());
        }
        return message;
    }
}
