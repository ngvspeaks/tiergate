package dev.tiergate.validate;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.Predicate;

/** JSON value types a {@link JsonShapeValidator} can require. */
public enum FieldType {
    STRING(JsonNode::isTextual),
    NUMBER(JsonNode::isNumber),
    INTEGER(JsonNode::isIntegralNumber),
    BOOLEAN(JsonNode::isBoolean),
    ARRAY(JsonNode::isArray),
    OBJECT(JsonNode::isObject);

    private final Predicate<JsonNode> test;

    FieldType(Predicate<JsonNode> test) {
        this.test = test;
    }

    boolean matches(JsonNode node) {
        return test.test(node);
    }
}
