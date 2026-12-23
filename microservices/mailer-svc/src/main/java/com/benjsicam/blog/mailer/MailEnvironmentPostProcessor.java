package com.benjsicam.blog.mailer;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * The SMTP connection, from the variables every implementation of the mailer reads.
 * SMTP_SECURE=true is TLS from the start (port 465 by default); otherwise the connection is
 * upgraded with STARTTLS when the server offers it (port 587 by default). Without SMTP_USER, no
 * login is attempted, as with a local relay or Mailpit. Spring's own properties (spring.mail.*) win
 * over these.
 */
public class MailEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** How long connecting, a reply of the server, or writing a mail may take. */
    private static final String TIMEOUT_MS = "10000";

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        boolean secure = "true".equals(environment.getProperty("SMTP_SECURE"));
        String protocol = secure ? "smtps" : "smtp";

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.mail.host", environment.getProperty("SMTP_HOST", "localhost"));
        properties.put("spring.mail.port", port(environment.getProperty("SMTP_PORT"), secure));
        properties.put("spring.mail.protocol", protocol);
        properties.put("spring.mail.default-encoding", "UTF-8");
        String prefix = "spring.mail.properties.mail." + protocol + ".";
        properties.put(prefix + "connectiontimeout", TIMEOUT_MS);
        properties.put(prefix + "timeout", TIMEOUT_MS);
        properties.put(prefix + "writetimeout", TIMEOUT_MS);
        if (!secure) {
            properties.put(prefix + "starttls.enable", "true");
        }

        String user = environment.getProperty("SMTP_USER");
        if (StringUtils.hasText(user)) {
            properties.put("spring.mail.username", user);
            properties.put("spring.mail.password", environment.getProperty("SMTP_PASS", ""));
            properties.put(prefix + "auth", "true");
        }

        String from = environment.getProperty("MAIL_FROM");
        if (StringUtils.hasText(from)) {
            properties.put("blog.mail.from", from);
        }

        environment
                .getPropertySources()
                .addLast(new MapPropertySource("blogMailDefaults", properties));
    }

    /**
     * The port to send to: a typo stops the service at startup, rather than send to another port
     * than configured.
     */
    static int port(String value, boolean secure) {
        if (!StringUtils.hasText(value)) {
            return secure ? 465 : 587;
        }
        try {
            int port = Integer.parseInt(value.strip());
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException notNumber) {
            // Refused below
        }
        throw new IllegalStateException("SMTP_PORT must be a port number, not \"" + value + "\"");
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
