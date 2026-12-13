package com.nextora.workspace.llm;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
class TaskTemplates {
    static final String VERSION = "v1";
    private final JsonMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final Map<String, Template> tasks = Map.of(
            "extract_job", load("extract_job"), "suggest_evidence", load("suggest_evidence"),
            "map_requirements", load("map_requirements"));

    record Template(String system, JsonNode schema) {}

    Template forPurpose(String purpose) {
        var template = tasks.get(purpose);
        if (template == null) throw new IllegalArgumentException("Unknown model task");
        return template;
    }

    <T> T decode(String purpose, String body, Class<T> type) {
        var schema = forPurpose(purpose).schema();
        if (body == null || body.length() > 256_000) throw new InvalidReply();
        try {
            JsonNode data = json.readTree(body);
            if (data == null || !matches(data, schema, schema)) throw new InvalidReply();
            return json.treeToValue(data, type);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new InvalidReply();
        }
    }

    // The bundled schemas use only this small, closed subset; an unknown type fails closed.
    private static boolean matches(JsonNode value, JsonNode schema, JsonNode root) {
        if (schema.has("$ref")) {
            return matches(value, root.at(schema.get("$ref").asString().substring(1)), root);
        }
        if (schema.has("anyOf")) {
            for (var choice : schema.get("anyOf")) if (matches(value, choice, root)) return true;
            return false;
        }
        var type = schema.path("type");
        if (type.isArray()) {
            for (var choice : type) if (isType(value, choice.asString())) return true;
            return false;
        }
        if (!isType(value, type.asString())) return false;
        if (value.isObject()) {
            for (var name : schema.path("required")) if (!value.has(name.asString())) return false;
            for (String name : value.propertyNames()) {
                var field = schema.path("properties").get(name);
                if (field == null || !matches(value.get(name), field, root)) return false;
            }
        } else if (value.isArray()) {
            for (var item : value) if (!matches(item, schema.path("items"), root)) return false;
        }
        if (schema.has("enum")) {
            for (var allowed : schema.get("enum")) if (allowed.equals(value)) return true;
            return false;
        }
        return true;
    }

    private static boolean isType(JsonNode value, String type) {
        return switch (type) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber() && value.canConvertToInt();
            case "null" -> value.isNull();
            default -> false;
        };
    }

    private Template load(String purpose) {
        return new Template(resource(purpose, ".txt"), json.readTree(resource(purpose, ".json")));
    }

    private static String resource(String purpose, String suffix) {
        try (var in = TaskTemplates.class.getResourceAsStream("/llm/" + VERSION + "/" + purpose + suffix)) {
            if (in == null) throw new IllegalStateException("Missing bundled model task resource");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bundled model task resource", e);
        }
    }

    static final class InvalidReply extends RuntimeException {
        InvalidReply() { super("INVALID_OUTPUT"); }
    }
}
