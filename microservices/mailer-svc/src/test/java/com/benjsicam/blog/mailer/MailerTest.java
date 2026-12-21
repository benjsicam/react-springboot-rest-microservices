package com.benjsicam.blog.mailer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

class MailerTest {

    @Test
    void failsWithoutTheAddressesTheMailServerQuoted() {
        MailSendException rejected =
                new MailSendException(
                        "Failed messages: 550 5.1.1 <jane@example.com>: Recipient address rejected",
                        new IllegalStateException(
                                "RCPT TO:<\"jane doe\"@example.com> refused, cc bob.o'neil@example.org"));

        MailDeliveryException failure = new MailDeliveryException(rejected, "jane@example.com");

        assertThat(failure.getMessage())
                .isEqualTo(
                        "org.springframework.mail.MailSendException: Failed messages: 550 5.1.1 <[address]>:"
                                + " Recipient address rejected; caused by java.lang.IllegalStateException: RCPT TO:<[address]>"
                                + " refused, cc [address]")
                .doesNotContain("example");
        assertThat(failure.getCause()).isNull();
        assertThat(failure.getStackTrace()).isEqualTo(rejected.getStackTrace());
    }

    @Test
    void failsToSendToAMailServerThatCannotBeReached() {
        JavaMailSenderImpl unreachable = new JavaMailSenderImpl();
        unreachable.setHost("127.0.0.1");
        unreachable.setPort(1);
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        SpringTemplateEngine templates = new SpringTemplateEngine();
        templates.setTemplateResolver(resolver);
        Mailer sender =
                new Mailer(
                        unreachable,
                        templates,
                        new MailerProperties(MailerProperties.DEFAULT_FROM),
                        new StaticListableBeanFactory()
                                .getBeanProvider(
                                        io.micrometer.observation.ObservationRegistry.class));
        Mail mail = new Mail(MailTemplate.WELCOME, "jane@example.com", Map.of("name", "Jane"));

        assertThatThrownBy(() -> sender.send(mail))
                .isInstanceOf(MailDeliveryException.class)
                .hasMessageContaining("Connection refused")
                .hasMessageNotContaining("jane@example.com");
    }

    @Test
    void writesListsAndQuotesAsPlainText() {
        assertThat(MailTemplate.show(java.util.List.of("name", "age"))).isEqualTo("name, age");
        assertThat(MailTemplate.show("  a\tb\n c ")).isEqualTo("a b c");
        assertThat(MailTemplate.quote("one\r\ntwo\r\rthree")).isEqualTo("> one\n> two\n>\n> three");
        assertThat(Addresses.redact(null, "jane@example.com")).isNull();
        assertThat(Addresses.redact("to JANE@example.com", "")).isEqualTo("to [address]");
    }
}
