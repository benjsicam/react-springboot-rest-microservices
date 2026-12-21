package com.benjsicam.blog.gateway.auth;

import com.benjsicam.blog.gateway.http.ApiError;
import com.benjsicam.blog.gateway.http.ErrorMessages;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Hashes and checks passwords with bcrypt (cost 10). A password is 8 characters to 72 bytes: bcrypt
 * reads no more than 72 bytes, so a longer one is refused rather than cut short.
 */
@Component
public class Passwords {

    static final int MIN_CHARACTERS = 8;
    static final int MAX_BYTES = 72;

    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(10);
    private volatile String dummyHash;

    /**
     * The bcrypt hash of a new password, or BAD_USER_INPUT for a password that is too short or too
     * long.
     */
    public String hash(String password) {
        if (password.codePointCount(0, password.length()) < MIN_CHARACTERS) {
            throw ApiError.userInput(ErrorMessages.PASSWORD_TOO_SHORT);
        }
        if (!fitsBcrypt(password)) {
            throw ApiError.userInput(ErrorMessages.PASSWORD_TOO_LONG);
        }
        return bcrypt.encode(password);
    }

    /** Whether a password is the one of a hash. No password over 72 bytes ever is. */
    public boolean matches(String password, String hash) {
        if (!fitsBcrypt(password) || hash == null || hash.isEmpty()) {
            return matchesNone(password);
        }
        return bcrypt.matches(password, hash);
    }

    /**
     * Checks a password against a hash of no account, for a login with an unknown email: it takes
     * as long as a wrong password, so that the response time does not tell whether an account
     * exists.
     */
    public boolean matchesNone(String password) {
        if (dummyHash == null) {
            dummyHash = bcrypt.encode(UUID.randomUUID().toString());
        }
        bcrypt.matches(fitsBcrypt(password) ? password : "not a password", dummyHash);
        return false;
    }

    private static boolean fitsBcrypt(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }
}
