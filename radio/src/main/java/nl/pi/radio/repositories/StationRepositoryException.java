package nl.pi.radio.repositories;

public class StationRepositoryException extends RuntimeException {

    public StationRepositoryException(String message) {
        super(message);
    }

    public StationRepositoryException(String message, Throwable cause) {
        super(message, cause);
    }
}
