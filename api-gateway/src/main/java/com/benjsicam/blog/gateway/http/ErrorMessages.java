package com.benjsicam.blog.gateway.http;

/** The messages of the errors the gateway itself shows clients, for people. */
public final class ErrorMessages {

    public static final String CSRF =
            "Requests that change data must be JSON (content-type: application/json) or carry"
                    + " the X-CSRF-Protection header.";
    public static final String EMAIL_TAKEN = "Email taken";
    public static final String INVALID_RESET_LINK =
            "This password reset link is invalid or has expired.";
    public static final String LOGIN_FAILED = "Unable to login";
    public static final String PAGE_ARGS_MIXED =
            "Page forward with first and after, or backward with last and before, not both.";
    public static final String PASSWORD_TOO_LONG = "Password must be at most 72 bytes.";
    public static final String PASSWORD_TOO_SHORT = "Password must be at least 8 characters.";
    public static final String POST_NOT_FOUND = "Post not found.";
    public static final String RECORD_NOT_FOUND = "Record not found.";
    public static final String RESET_PASSWORD_FAILED =
            "Error resetting password. Kindly check your passwords.";
    public static final String SEARCH_UNAVAILABLE =
            "Search is unavailable right now. Try again in a moment.";
    public static final String TOO_MANY_ATTEMPTS = "Too many attempts. Try again later.";
    public static final String UNAUTHORIZED = "Unauthorized";
    public static final String UNEXPECTED = "Unexpected error.";
    public static final String UPDATE_EMAIL_FAILED =
            "Error updating email. Kindly check the email or password provided";
    public static final String UPDATE_PASSWORD_FAILED =
            "Error updating password. Kindly check your passwords.";
    public static final String UUID_EXPECTED = "Validation failed (uuid is expected)";

    private ErrorMessages() {}

    public static String invalidJson(String name) {
        return name + " must be a JSON value.";
    }

    public static String pageSizeOutOfRange(int max) {
        return "first and last must be between 1 and " + max + ".";
    }

    public static String tooDeep(String name, int max) {
        return name + " must not nest deeper than " + max + " levels.";
    }
}
