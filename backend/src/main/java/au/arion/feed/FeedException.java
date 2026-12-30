package au.arion.feed;

/** The feed returned data that cannot be trusted. The race is skipped, never half-written. */
public class FeedException extends RuntimeException {
    public FeedException(String message) {
        super(message);
    }

    public FeedException(String message, Throwable cause) {
        super(message, cause);
    }
}
