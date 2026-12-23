package com.benjsicam.blog.mailer;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The mails the service sends, by template name. Only these can be sent: the HTML of each is the
 * Thymeleaf template {@code templates/mail/<name>.html}, and its plain text alternative, for mail
 * clients that show no HTML and for spam filters, which distrust HTML-only mail, is written here.
 */
public enum MailTemplate {
    WELCOME(
            "welcome",
            "Welcome to REST Blog",
            Map.of("name", FieldType.TEXT),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("name")) + ",",
                            "Welcome to REST Blog! Your account is ready: you can log in with this email address and start"
                                    + " writing posts.")),

    PASSWORD_CHANGED(
            "password-changed",
            "Your password was changed",
            Map.of("name", FieldType.TEXT),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("name")) + ",",
                            "The password of your REST Blog account was just changed, and every device that was logged in has"
                                    + " been logged out.",
                            "If you did not make this change, reset your password now from the login page, as someone else"
                                    + " may know it.")),

    PASSWORD_RESET(
            "password-reset",
            "Reset your password",
            orderedFields(
                    "name",
                    FieldType.TEXT,
                    "resetUrl",
                    FieldType.URL,
                    "expiresInMinutes",
                    FieldType.MINUTES),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("name")) + ",",
                            "Someone asked to reset the password of your REST Blog account. If it was you, choose a new"
                                    + " password here:",
                            show(context.get("resetUrl")),
                            "The link works once, for "
                                    + show(context.get("expiresInMinutes"))
                                    + " minutes. If you did not ask for it, ignore this email: your password stays as it is.")),

    EMAIL_CHANGED(
            "email-changed",
            "Your email address was changed",
            Map.of("name", FieldType.TEXT),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("name")) + ",",
                            "This address is now the email of your REST Blog account: use it to log in from now on. Every"
                                    + " device that was logged in has been logged out.")),

    EMAIL_CHANGED_PREVIOUS(
            "email-changed-previous",
            "Your email address was changed",
            Map.of("name", FieldType.TEXT),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("name")) + ",",
                            "The email of your REST Blog account was just changed, so this address is no longer linked to it,"
                                    + " and every device that was logged in has been logged out.",
                            "If you did not make this change, contact us right away: someone else may have access to your"
                                    + " account.")),

    PROFILE_UPDATED(
            "profile-updated",
            "Your profile was updated",
            orderedFields("name", FieldType.TEXT, "changes", FieldType.LIST),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("name")) + ",",
                            "Your REST Blog profile was updated. Changed: "
                                    + show(context.get("changes"))
                                    + ".",
                            "If you did not make this change, change your password, as someone else may have access to your"
                                    + " account.")),

    NEW_COMMENT(
            "new-comment",
            "New comment on your post",
            orderedFields(
                    "postAuthor", FieldType.TEXT,
                    "commentAuthor", FieldType.TEXT,
                    "comment", FieldType.TEXT,
                    "post", FieldType.TEXT),
            context ->
                    paragraphs(
                            "Hi " + show(context.get("postAuthor")) + ",",
                            show(context.get("commentAuthor"))
                                    + " commented on your post \""
                                    + show(context.get("post"))
                                    + "\":",
                            quote(context.get("comment"))));

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|\r|\n");

    private final String templateName;
    private final String subject;
    private final Map<String, FieldType> fields;
    private final Function<Map<String, Object>, String> text;

    MailTemplate(
            String templateName,
            String subject,
            Map<String, FieldType> fields,
            Function<Map<String, Object>, String> text) {
        this.templateName = templateName;
        this.subject = subject;
        this.fields = fields;
        this.text = text;
    }

    /** The template of a name, as callers give it. */
    public static Optional<MailTemplate> named(String name) {
        return Arrays.stream(values())
                .filter(template -> template.templateName.equals(name))
                .findFirst();
    }

    public String templateName() {
        return templateName;
    }

    public String subject() {
        return subject;
    }

    /**
     * Every field the template reads, all required, in the order they are checked. Nothing else
     * reaches it.
     */
    public Map<String, FieldType> fields() {
        return fields;
    }

    /** The plain text of the mail, from a context checked against {@link #fields}. */
    public String text(Map<String, Object> context) {
        return text.apply(context);
    }

    /** Fields in the order given, which is the order they are checked in. */
    private static Map<String, FieldType> orderedFields(Object... namesAndTypes) {
        Map<String, FieldType> fields = new LinkedHashMap<>();
        for (int i = 0; i < namesAndTypes.length; i += 2) {
            fields.put((String) namesAndTypes[i], (FieldType) namesAndTypes[i + 1]);
        }
        return fields;
    }

    /**
     * A value of a checked context as one line of text, a list joined with commas: a line break in
     * a name or a title would otherwise start a paragraph of its own, which would read as the
     * mail's own words.
     */
    static String show(Object value) {
        String text =
                value instanceof List<?> list
                        ? String.join(", ", list.stream().map(String::valueOf).toList())
                        : String.valueOf(value);
        return WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    /**
     * Text quoted on every line, as mail clients quote, so that no line of it reads as the mail's
     * own words.
     */
    static String quote(Object value) {
        return String.join(
                "\n",
                Arrays.stream(LINE_BREAK.split(String.valueOf(value), -1))
                        .map(line -> line.isEmpty() ? ">" : "> " + line)
                        .toList());
    }

    /** Paragraphs of plain text, separated by a blank line. */
    private static String paragraphs(String... paragraphs) {
        return String.join("\n\n", paragraphs) + "\n";
    }
}
