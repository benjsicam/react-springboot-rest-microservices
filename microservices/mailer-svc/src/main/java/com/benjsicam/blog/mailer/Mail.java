package com.benjsicam.blog.mailer;

import java.util.Map;

/**
 * A mail to send, checked.
 *
 * @param to one plain address
 * @param context the template's fields, and nothing else
 */
public record Mail(MailTemplate template, String to, Map<String, Object> context) {}
