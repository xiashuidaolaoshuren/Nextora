package com.nextora.workspace.evidence;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class EvidenceRequestReader {

    private static final Set<String> CREATE_FIELDS =
            Set.of("kind", "title", "description", "organization", "startDate", "endDate");

    private EvidenceRequestReader() {}

    static EvidenceDtos.CreateRequest readCreate(byte[] body, ObjectMapper mapper) {
        JsonNode root = object(body, mapper);
        List<FieldError> errors = new ArrayList<>();
        root.propertyNames().forEach(name -> {
            if (!CREATE_FIELDS.contains(name)) errors.add(new FieldError(name, "READ_ONLY"));
        });
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
        var request = new EvidenceDtos.CreateRequest(
                text(root, "kind", errors),
                text(root, "title", errors),
                text(root, "description", errors),
                text(root, "organization", errors),
                text(root, "startDate", errors),
                text(root, "endDate", errors));
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
        EvidenceValidation.validateCreate(request);
        return request;
    }

    static EvidenceDtos.PatchRequest readPatch(byte[] body, ObjectMapper mapper) {
        JsonNode root = object(body, mapper);
        List<FieldError> errors = new ArrayList<>();
        root.propertyNames().forEach(name -> {
            if (!CREATE_FIELDS.contains(name)) errors.add(new FieldError(name, "READ_ONLY"));
        });
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
        var request = new EvidenceDtos.PatchRequest(
                optional(root, "kind", errors),
                optional(root, "title", errors),
                optional(root, "description", errors),
                optional(root, "organization", errors),
                optional(root, "startDate", errors),
                optional(root, "endDate", errors));
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
        return request;
    }

    static EvidenceDtos.ReviewRequest readReview(byte[] body, ObjectMapper mapper) {
        JsonNode root = object(body, mapper);
        List<FieldError> errors = new ArrayList<>();
        root.propertyNames().forEach(name -> {
            if (!Set.of("decision", "edits").contains(name)) errors.add(new FieldError(name, "READ_ONLY"));
        });
        String decision = text(root, "decision", errors);
        if (decision == null) {
            JsonNode rawDecision = root.get("decision");
            if (rawDecision == null || rawDecision.isNull()) {
                errors.add(new FieldError("decision", "MISSING"));
            }
        } else if (!Set.of("confirm", "reject", "withdraw").contains(decision)) {
            errors.add(new FieldError("decision", "INVALID"));
        }
        JsonNode editsNode = root.get("edits");
        EvidenceDtos.PatchRequest edits = null;
        if (editsNode != null && !editsNode.isNull()) {
            if (!editsNode.isObject()) {
                errors.add(new FieldError("edits", "EXPECTED_OBJECT"));
            } else {
                editsNode.propertyNames().forEach(name -> {
                    if (!CREATE_FIELDS.contains(name)) errors.add(new FieldError("edits." + name, "READ_ONLY"));
                });
                edits = new EvidenceDtos.PatchRequest(
                        optional(editsNode, "kind", errors),
                        optional(editsNode, "title", errors),
                        optional(editsNode, "description", errors),
                        optional(editsNode, "organization", errors),
                        optional(editsNode, "startDate", errors),
                        optional(editsNode, "endDate", errors));
            }
        }
        if (edits != null && !"confirm".equals(decision)) {
            errors.add(new FieldError("edits", "INVALID"));
        }
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
        return new EvidenceDtos.ReviewRequest(decision, edits);
    }

    private static JsonNode object(byte[] body, ObjectMapper mapper) {
        if (body == null || body.length == 0) throw new ValidationFailure(List.of(new FieldError("body", "MISSING")));
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (Exception e) {
            throw new ValidationFailure(List.of(new FieldError("body", "INVALID_JSON")));
        }
        if (root == null || !root.isObject()) {
            throw new ValidationFailure(List.of(new FieldError("body", "EXPECTED_OBJECT")));
        }
        return root;
    }

    private static JsonOptional<String> optional(JsonNode root, String field, List<FieldError> errors) {
        JsonNode value = root.get(field);
        if (value == null) return JsonOptional.absent();
        if (value.isNull()) return JsonOptional.ofNull();
        if (!value.isString()) {
            errors.add(new FieldError(field, "EXPECTED_STRING"));
            return JsonOptional.absent();
        }
        return JsonOptional.of(value.asString());
    }

    private static String text(JsonNode root, String field, List<FieldError> errors) {
        JsonNode value = root.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isString()) {
            errors.add(new FieldError(field, "EXPECTED_STRING"));
            return null;
        }
        return value.asString();
    }
}
