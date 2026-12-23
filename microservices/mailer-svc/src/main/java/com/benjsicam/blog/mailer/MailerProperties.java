package com.benjsicam.blog.mailer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param from the sender of every mail (MAIL_FROM)
 */
@ConfigurationProperties("blog.mail")
public record MailerProperties(@DefaultValue(MailerProperties.DEFAULT_FROM) String from) {

    public static final String DEFAULT_FROM = "\"REST Blog\" <no-reply@localhost>";
}
