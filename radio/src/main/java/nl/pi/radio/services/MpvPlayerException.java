package nl.pi.radio.services;

public class MpvPlayerException extends RuntimeException {

    public MpvPlayerException(String message) {
        super(message);
    }

    public MpvPlayerException(String message, Throwable cause) {
        super(message, cause);
    }
}
