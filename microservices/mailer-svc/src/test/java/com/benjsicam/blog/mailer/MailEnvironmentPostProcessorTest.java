package com.benjsicam.blog.mailer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class MailEnvironmentPostProcessorTest {

    private final MailEnvironmentPostProcessor processor = new MailEnvironmentPostProcessor();

    private MockEnvironment process(MockEnvironment environment) {
        processor.postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }

    @Test
    void upgradesToTlsWhenTheServerOffersItWithoutLoggingIn() {
        MockEnvironment environment = process(new MockEnvironment());

        assertThat(environment.getProperty("spring.mail.host")).isEqualTo("localhost");
        assertThat(environment.getProperty("spring.mail.port")).isEqualTo("587");
        assertThat(environment.getProperty("spring.mail.protocol")).isEqualTo("smtp");
        assertThat(environment.getProperty("spring.mail.properties.mail.smtp.starttls.enable"))
                .isEqualTo("true");
        assertThat(environment.getProperty("spring.mail.username")).isNull();
        assertThat(environment.getProperty("blog.mail.from")).isNull();
    }

    @Test
    void sendsOverTlsAndLogsInWhenToldTo() {
        MockEnvironment environment =
                process(
                        new MockEnvironment()
                                .withProperty("SMTP_HOST", "smtp.example.com")
                                .withProperty("SMTP_SECURE", "true")
                                .withProperty("SMTP_USER", "blog")
                                .withProperty("SMTP_PASS", "secret")
                                .withProperty("MAIL_FROM", "Blog <blog@example.com>"));

        assertThat(environment.getProperty("spring.mail.host")).isEqualTo("smtp.example.com");
        assertThat(environment.getProperty("spring.mail.port")).isEqualTo("465");
        assertThat(environment.getProperty("spring.mail.protocol")).isEqualTo("smtps");
        assertThat(environment.getProperty("spring.mail.properties.mail.smtps.auth"))
                .isEqualTo("true");
        assertThat(environment.getProperty("spring.mail.username")).isEqualTo("blog");
        assertThat(environment.getProperty("spring.mail.password")).isEqualTo("secret");
        assertThat(environment.getProperty("blog.mail.from")).isEqualTo("Blog <blog@example.com>");
    }

    @Test
    void refusesAPortThatIsNotOne() {
        assertThat(MailEnvironmentPostProcessor.port(" 2525 ", false)).isEqualTo(2525);
        for (String port : new String[] {"25x", "0", "65536"}) {
            assertThatThrownBy(() -> MailEnvironmentPostProcessor.port(port, false))
                    .hasMessage("SMTP_PORT must be a port number, not \"" + port + "\"");
        }
    }
}
