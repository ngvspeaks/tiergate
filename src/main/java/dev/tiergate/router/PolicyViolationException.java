package dev.tiergate.router;

/** A call was about to break the routing policy. Indicates a bug; never caught by the router. */
public final class PolicyViolationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PolicyViolationException(String message) {
        super(message);
    }
}
