package dev.tiergate.model;

/**
 * Thrown by a {@link ModelClient} when a call fails.
 *
 * <p>Contract: the message must be safe to log. It must not contain the prompt,
 * the response body, or any credential. The router records this message; for any
 * other exception type it records only the class name.
 */
public class ModelCallException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ModelCallException(String safeMessage) {
        super(safeMessage);
    }

    public ModelCallException(String safeMessage, Throwable cause) {
        super(safeMessage, cause);
    }
}
