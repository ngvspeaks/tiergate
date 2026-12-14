package dev.tiergate.validate;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Accepts output that is a single JSON object with the required top-level fields and types.
 * Extra fields are allowed. Trailing content and duplicate keys are rejected.
 */
public final class JsonShapeValidator implements Validator {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build();

    private final Map<String, FieldType> required;

    private JsonShapeValidator(Map<String, FieldType> required) {
        this.required = Map.copyOf(required);
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public Verdict validate(String output) {
        JsonNode root;
        try {
            root = MAPPER.readTree(CodeFence.unwrap(output));
        } catch (JsonProcessingException e) {
            // Location only: the parser message can echo parts of the output.
            var loc = e.getLocation();
            return Verdict.fail(loc == null
                    ? "invalid JSON"
                    : "invalid JSON at line %d, column %d".formatted(loc.getLineNr(), loc.getColumnNr()));
        }
        if (root == null || !root.isObject()) {
            return Verdict.fail("expected a JSON object at top level");
        }
        for (var field : required.entrySet()) {
            JsonNode value = root.get(field.getKey());
            if (value == null || value.isNull()) {
                return Verdict.fail("missing field '%s'".formatted(field.getKey()));
            }
            if (!field.getValue().matches(value)) {
                return Verdict.fail("field '%s' should be %s but was %s"
                        .formatted(field.getKey(), field.getValue(), value.getNodeType()));
            }
        }
        return Verdict.ok();
    }

    public static final class Builder {
        private final Map<String, FieldType> required = new LinkedHashMap<>();

        public Builder require(String field, FieldType type) {
            required.put(field, type);
            return this;
        }

        public JsonShapeValidator build() {
            return new JsonShapeValidator(required);
        }
    }
}
