package dev.tiergate.model;

/**
 * A model endpoint. Implementations may be local, hosted, or fake.
 * Implementations must not log the prompt.
 */
@FunctionalInterface
public interface ModelClient {

    /**
     * Sends the prompt and returns the model's answer.
     *
     * @throws RuntimeException if the call fails; the router records it as a failed attempt
     */
    Completion complete(String prompt);

    /**
     * True if calls send the prompt off this machine. Clients that talk to a remote
     * server must override this; {@code RouterConfig} refuses a remote client on a
     * tier that is not hosted, so a SENSITIVE prompt cannot leave by misconfiguration.
     */
    default boolean isRemote() {
        return false;
    }
}
