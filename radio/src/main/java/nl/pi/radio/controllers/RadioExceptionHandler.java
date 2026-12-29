package nl.pi.radio.controllers;

import lombok.extern.slf4j.Slf4j;
import nl.pi.radio.services.RadioPlayTimeoutException;
import nl.pi.radio.services.RadioPlaybackException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;

@Slf4j
@RestControllerAdvice
public class RadioExceptionHandler {

    @ExceptionHandler({RadioPlayTimeoutException.class, RadioPlaybackException.class})
    public ProblemDetail handlePlaybackFailure(RuntimeException exception, HttpServletRequest request) {
        log.error("Radio playback failed", exception);
        return problemDetail(HttpStatus.INTERNAL_SERVER_ERROR, exception.getMessage(), request);
    }

    // De exception wordt niet gelogd, omdat die de aangeleverde URL kan bevatten.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleInvalidRequest(HttpServletRequest request) {
        log.warn("Ongeldig radioverzoek ontvangen");
        return problemDetail(HttpStatus.BAD_REQUEST,
                "Geef een JSON-body met een geldige http- of https-URL.", request);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleRadioFailure(Exception exception, HttpServletRequest request) {
        log.error("Radioverzoek mislukt", exception);
        return problemDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Het radioverzoek kon niet worden uitgevoerd. Controleer de serverlogs.", request);
    }

    private ProblemDetail problemDetail(HttpStatus status, String detail, HttpServletRequest request) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(status, detail);
        problemDetail.setType(URI.create("about:blank"));
        problemDetail.setInstance(URI.create(request.getRequestURI()));
        return problemDetail;
    }
}
