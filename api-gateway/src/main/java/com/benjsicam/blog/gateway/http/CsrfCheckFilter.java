package com.benjsicam.blog.gateway.http;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * CSRF prevention without tokens: a request that changes data must be JSON, which a page on another
 * site can only send after a CORS preflight, or carry the {@value #HEADER} header, which needs one
 * too. HTML forms send neither. Checked before the body is read.
 */
public class CsrfCheckFilter extends OncePerRequestFilter {

    /** The header that lets a request without a JSON body through, such as a logout. */
    public static final String HEADER = "x-csrf-protection";

    /** The methods that only read, and so need no CSRF prevention. */
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final HandlerExceptionResolver errors;

    public CsrfCheckFilter(HandlerExceptionResolver errors) {
        this.errors = errors;
    }

    /** Whether a request may go through CSRF prevention. */
    public static boolean passes(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod()) || request.getHeader(HEADER) != null) {
            return true;
        }
        String contentType = request.getHeader(HttpHeaders.CONTENT_TYPE);
        if (contentType == null) {
            return false;
        }
        String mediaType = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return "application/json".equals(mediaType);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (passes(request)) {
            chain.doFilter(request, response);
        } else {
            errors.resolveException(
                    request, response, null, new ApiError(ErrorCode.FORBIDDEN, ErrorMessages.CSRF));
        }
    }
}
