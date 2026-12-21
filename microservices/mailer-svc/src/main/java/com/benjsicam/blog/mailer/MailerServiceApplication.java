package com.benjsicam.blog.mailer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** mailer-svc: the mails of the blog over gRPC, rendered from templates and sent over SMTP. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class MailerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MailerServiceApplication.class, args);
    }
}
