package nl.pi.radio.services;

public class RadioPlayTimeoutException extends RuntimeException {

    public RadioPlayTimeoutException(String message) {
        super(message);
    }
}
