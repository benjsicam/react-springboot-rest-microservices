package com.benjsicam.blog.gateway.http;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

class FallbackErrorControllerTest {

    private final FallbackErrorController controller = new FallbackErrorController();

    private static MockHttpServletRequest error(Object status) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        request.setAttribute(RequestTrackingFilter.REQUEST_ID_ATTRIBUTE, "req-1");
        return request;
    }

    @Test
    void answersAClientErrorWithItsReason() {
        ResponseEntity<ErrorBody> response = controller.error(error(400));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody())
                .isEqualTo(new ErrorBody(400, ErrorCode.BAD_REQUEST, "Bad Request", null));
    }

    @Test
    void masksAServerErrorAndGivesTheRequestId() {
        ResponseEntity<ErrorBody> response = controller.error(error(503));

        assertThat(response.getBody())
                .isEqualTo(
                        new ErrorBody(
                                503,
                                ErrorCode.SERVICE_UNAVAILABLE,
                                ErrorMessages.UNEXPECTED,
                                "req-1"));
    }

    @Test
    void answersAnUnknownStatusAsUnexpected() {
        assertThat(controller.error(error(499)).getBody())
                .isEqualTo(
                        new ErrorBody(499, ErrorCode.BAD_REQUEST, ErrorMessages.UNEXPECTED, null));
        assertThat(controller.error(error(null)).getBody())
                .isEqualTo(
                        new ErrorBody(
                                500,
                                ErrorCode.INTERNAL_SERVER_ERROR,
                                ErrorMessages.UNEXPECTED,
                                "req-1"));
    }

    @Test
    void leavesOutARequestIdThatIsNotOne() {
        MockHttpServletRequest request = error(500);
        request.removeAttribute(RequestTrackingFilter.REQUEST_ID_ATTRIBUTE);

        assertThat(controller.error(request).getBody().requestId()).isNull();
    }
}
