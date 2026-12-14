package dev.tiergate.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.ModelClient;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * A {@link ModelClient} for any server that speaks the OpenAI chat-completions format,
 * such as Ollama ({@code http://localhost:11434/v1/chat/completions}) or a hosted API.
 *
 * <p>Security:
 * <ul>
 *   <li>The API key is read once from the environment variable named in the config.</li>
 *   <li>This class does no logging. Exceptions carry only the HTTP status, the host, or an
 *       exception type: never the prompt, the response body, or the key.</li>
 *   <li>Redirects are not followed, so a request cannot be bounced to another host.</li>
 *   <li>Plain HTTP is refused except to localhost (see {@link ClientConfig}).</li>
 * </ul>
 *
 * <p>If the server omits {@code usage}, token counts are estimated as characters / 4.
 * Costs in the ledger are then approximate for this client.
 */
public final class OpenAiCompatibleClient implements ModelClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ClientConfig config;
    private final HttpClient http;
    private final Optional<String> bearer;

    public OpenAiCompatibleClient(ClientConfig config) {
        this(config, System::getenv, defaultHttpClient(config));
    }

    /** For tests: environment lookup and HTTP client are injectable. */
    OpenAiCompatibleClient(ClientConfig config, UnaryOperator<String> env, HttpClient http) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = Objects.requireNonNull(http, "http");
        this.bearer = config.apiKeyEnvVar().map(name -> readKey(name, env));
    }

    private static HttpClient defaultHttpClient(ClientConfig config) {
        return HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private static String readKey(String envVar, UnaryOperator<String> env) {
        String value = env.apply(envVar);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("environment variable " + envVar + " is not set");
        }
        return value.strip();
    }

    @Override
    public Completion complete(String prompt) {
        HttpRequest.Builder request = HttpRequest.newBuilder(config.endpoint())
                .timeout(config.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody(prompt), StandardCharsets.UTF_8));
        bearer.ifPresent(key -> request.header("Authorization", "Bearer " + key));

        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new ModelCallException("request to " + host() + " timed out");
        } catch (IOException e) {
            throw new ModelCallException("I/O error calling " + host() + " (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelCallException("interrupted calling " + host());
        }

        int status = response.statusCode();
        if (status < 200 || status > 299) {
            // The body is not included: servers often echo the request back in error messages.
            throw new ModelCallException("HTTP " + status + " from " + host());
        }
        return parse(response.body(), prompt);
    }

    String requestBody(String prompt) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", config.model());
        body.putArray("messages").addObject()
                .put("role", "user")
                .put("content", prompt);
        body.put("temperature", 0);
        body.put("stream", false);
        config.maxOutputTokens().ifPresent(max -> body.put("max_tokens", max));
        try {
            return MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new ModelCallException("could not encode request");
        }
    }

    private Completion parse(String body, String prompt) {
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw new ModelCallException("unparseable response from " + host());
        }
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (!content.isTextual()) {
            throw new ModelCallException("response from " + host() + " has no message content");
        }
        String text = content.asText();
        JsonNode usage = root.path("usage");
        int in = tokens(usage.path("prompt_tokens"), prompt);
        int out = tokens(usage.path("completion_tokens"), text);
        return new Completion(text, in, out);
    }

    private static int tokens(JsonNode reported, String fallbackText) {
        if (reported.canConvertToInt() && reported.asInt() >= 0) {
            return reported.asInt();
        }
        return Math.max(1, (fallbackText.length() + 3) / 4);
    }

    /** True unless the endpoint is a loopback address. */
    @Override
    public boolean isRemote() {
        return !config.isLoopback();
    }

    private String host() {
        return config.endpoint().getHost();
    }

    /** Model and host only. */
    @Override
    public String toString() {
        return "OpenAiCompatibleClient[model=%s, host=%s, auth=%s]"
                .formatted(config.model(), host(), bearer.isPresent() ? "env:" + config.apiKeyEnvVar().orElseThrow() : "none");
    }
}
