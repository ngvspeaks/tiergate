package dev.tiergate.client;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Settings for an {@link OpenAiCompatibleClient}. Holds the <em>name</em> of the environment
 * variable with the API key, never the key itself.
 *
 * @param endpoint        full chat-completions URL
 * @param model           model name sent in the request
 * @param apiKeyEnvVar    environment variable holding the API key; empty for servers without auth
 * @param connectTimeout  TCP/TLS connect timeout
 * @param requestTimeout  timeout for the whole request
 * @param maxOutputTokens cap sent as {@code max_tokens}; empty to let the server decide
 */
public record ClientConfig(URI endpoint, String model, Optional<String> apiKeyEnvVar,
                           Duration connectTimeout, Duration requestTimeout, Optional<Integer> maxOutputTokens) {

    public static final URI OLLAMA_ENDPOINT = URI.create("http://localhost:11434/v1/chat/completions");

    public ClientConfig {
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(apiKeyEnvVar, "apiKeyEnvVar");
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        Objects.requireNonNull(maxOutputTokens, "maxOutputTokens");
        if (model.isBlank()) {
            throw new IllegalArgumentException("model must not be blank");
        }
        requireSafeTransport(endpoint);
    }

    /** A local Ollama server: plain HTTP on localhost, no key. */
    public static ClientConfig ollama(String model) {
        return new ClientConfig(OLLAMA_ENDPOINT, model, Optional.empty(),
                Duration.ofSeconds(5), Duration.ofSeconds(120), Optional.empty());
    }

    /** A hosted API over HTTPS, authenticated with the key in {@code apiKeyEnvVar}. */
    public static ClientConfig hosted(URI endpoint, String model, String apiKeyEnvVar) {
        return new ClientConfig(endpoint, model, Optional.of(apiKeyEnvVar),
                Duration.ofSeconds(10), Duration.ofSeconds(60), Optional.empty());
    }

    public ClientConfig withRequestTimeout(Duration timeout) {
        return new ClientConfig(endpoint, model, apiKeyEnvVar, connectTimeout, timeout, maxOutputTokens);
    }

    public ClientConfig withMaxOutputTokens(int max) {
        return new ClientConfig(endpoint, model, apiKeyEnvVar, connectTimeout, requestTimeout, Optional.of(max));
    }

    /** True if requests stay on this machine. */
    public boolean isLoopback() {
        return isLoopbackHost(endpoint.getHost());
    }

    /** HTTPS everywhere, except plain HTTP to a loopback address. */
    private static void requireSafeTransport(URI endpoint) {
        String scheme = endpoint.getScheme();
        if (endpoint.getHost() == null) {
            throw new IllegalArgumentException("endpoint must have a host");
        }
        if ("https".equalsIgnoreCase(scheme)) {
            return;
        }
        if ("http".equalsIgnoreCase(scheme) && isLoopbackHost(endpoint.getHost())) {
            return;
        }
        throw new IllegalArgumentException(
                "endpoint must use https unless it is on localhost: " + endpoint.getScheme() + "://" + endpoint.getHost());
    }

    private static boolean isLoopbackHost(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (h.equalsIgnoreCase("localhost")) {
            return true;
        }
        // Only literal addresses are checked; no DNS lookup is made for names.
        if (!h.matches("[0-9.]+") && !h.contains(":")) {
            return false;
        }
        try {
            return InetAddress.getByName(h).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
