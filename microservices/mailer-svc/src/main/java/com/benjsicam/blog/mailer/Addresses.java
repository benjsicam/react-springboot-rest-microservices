package com.benjsicam.blog.mailer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The email addresses the service is given, which it never logs. */
public final class Addresses {

    private static final int MAX_LENGTH = 254;

    private static final Pattern SINGLE_ADDRESS =
            Pattern.compile(
                    "^[^\\s@,;:<>()\\[\\]\\\\\"]+@[^\\s@,;:<>()\\[\\]\\\\\"]+\\.[^\\s@,;:<>()\\[\\]\\\\\"]+$");

    /**
     * What looks like an email address in a message: a local part (quoted, or with any character an
     * address may have unquoted, apostrophes included), then a domain. The same pattern as the
     * other implementations' mailers.
     */
    private static final Pattern EMAIL_ADDRESS =
            Pattern.compile(
                    "(?:\"[^\"\\r\\n]*\"|[^\\s<>\"@,;:()\\[\\]]+)@[^\\s<>\"'@,;:()\\[\\]]+");

    private static final String REDACTED = "[address]";

    private Addresses() {}

    /**
     * Whether a recipient is one plain address. A list (commas, semicolons), a display name or a
     * line break would let the caller send the mail to more people, or add headers.
     */
    public static boolean isSingleAddress(String to) {
        return to.length() <= MAX_LENGTH && SINGLE_ADDRESS.matcher(to).matches();
    }

    /**
     * A text with neither the recipient, however it is written, nor anything else that looks like
     * an address.
     */
    public static String redact(String text, String to) {
        if (text == null) {
            return null;
        }
        String withoutRecipient = to.isEmpty() ? text : text.replace(to, REDACTED);
        return EMAIL_ADDRESS
                .matcher(withoutRecipient)
                .replaceAll(Matcher.quoteReplacement(REDACTED));
    }
}
