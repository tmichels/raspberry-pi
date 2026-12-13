package nl.pi.radio.config;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    @Test
    void logsArrivalBeforeProcessingAndCompletionWithoutSensitiveInput(CapturedOutput output) throws Exception {
        var request = new MockHttpServletRequest("POST", "/radio/api/radio/play");
        request.setQueryString("token=secret-query");
        request.addHeader("Authorization", "Bearer secret-header");
        request.setContent("secret-body".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (incoming, outgoing) -> {
            assertThat(output.getOut()).contains("Incoming request: POST /radio/api/radio/play")
                    .doesNotContain("Request completed");
            response.setStatus(204);
        });

        assertThat(output.getOut()).contains("Request completed: POST /radio/api/radio/play -> 204 in ")
                .doesNotContain("secret-query", "secret-header", "secret-body");
    }

    @Test
    void logsTheExceptionAndPropagatesIt(CapturedOutput output) {
        var request = new MockHttpServletRequest("GET", "/radio/api/radio/status");
        var response = new MockHttpServletResponse();
        var failure = new ServletException("Request processing failed");

        assertThatThrownBy(() -> filter.doFilter(request, response, (incoming, outgoing) -> {
            throw failure;
        })).isSameAs(failure);

        assertThat(output.getOut()).contains("Request failed: GET /radio/api/radio/status after ")
                .contains("jakarta.servlet.ServletException: Request processing failed")
                .doesNotContain("Request completed");
    }
}
