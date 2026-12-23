package com.benjsicam.blog.mailer;

import java.util.ArrayList;
import java.util.List;

/**
 * A failure to send a mail, without the email addresses in it: SMTP servers quote the recipient in
 * their replies ("550 5.1.1 &lt;jane@example.com&gt;: Recipient address rejected"), Jakarta Mail
 * adds the replies and the rejected addresses to its exceptions, and the failure reaches the logs
 * and the traces. The messages of the failure and its causes are kept, redacted, and its stack; the
 * causes themselves, which hold the addresses, are not.
 */
public class MailDeliveryException extends RuntimeException {

    public MailDeliveryException(Throwable failure, String to) {
        super(describe(failure, to));
        setStackTrace(failure.getStackTrace());
    }

    private static String describe(Throwable failure, String to) {
        List<String> causes = new ArrayList<>();
        for (Throwable cause = failure;
                cause != null && causes.size() < 10;
                cause = cause.getCause()) {
            String message = Addresses.redact(cause.getMessage(), to);
            causes.add(cause.getClass().getName() + (message == null ? "" : ": " + message));
        }
        return String.join("; caused by ", causes);
    }
}
