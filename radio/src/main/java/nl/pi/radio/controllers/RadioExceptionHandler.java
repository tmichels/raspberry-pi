package nl.pi.radio.controllers;

import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.services.RadioPlayTimeoutException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;

@Slf4j
@RestControllerAdvice
public class RadioExceptionHandler {

    @ExceptionHandler(RadioPlayTimeoutException.class)
    public ProblemDetail handlePlayTimeout(RadioPlayTimeoutException exception, HttpServletRequest request) {
        log.error("Radio playback timed out", exception);
        return problemDetail(exception.getMessage(), request);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleRadioFailure(Exception exception, HttpServletRequest request) {
        log.error("Radioverzoek mislukt", exception);
        return problemDetail(
                "Het radioverzoek kon niet worden uitgevoerd. Controleer de serverlogs.", request);
    }

    private ProblemDetail problemDetail(String detail, HttpServletRequest request) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, detail);
        problemDetail.setType(URI.create("about:blank"));
        problemDetail.setInstance(URI.create(request.getRequestURI()));
        return problemDetail;
    }
}
