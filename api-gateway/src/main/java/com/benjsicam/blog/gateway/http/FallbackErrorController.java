package com.benjsicam.blog.gateway.http;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Answers the errors that never reach a controller, such as a request the servlet container
 * refuses, with an {@link ErrorBody} like every other error, instead of Spring Boot's own error
 * page.
 */
@Hidden
@RestController
public class FallbackErrorController implements ErrorController {

    @RequestMapping("/error")
    ResponseEntity<ErrorBody> error(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status =
                code instanceof Integer value ? value : HttpStatus.INTERNAL_SERVER_ERROR.value();
        HttpStatus httpStatus = HttpStatus.resolve(status);
        String message =
                status >= 500 || httpStatus == null
                        ? ErrorMessages.UNEXPECTED
                        : httpStatus.getReasonPhrase();
        Object requestId = request.getAttribute(RequestTrackingFilter.REQUEST_ID_ATTRIBUTE);
        ErrorBody body =
                new ErrorBody(
                        status,
                        ErrorCode.of(status),
                        message,
                        status >= 500 && requestId instanceof String id ? id : null);
        return ResponseEntity.status(status).body(body);
    }
}
