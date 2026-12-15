package com.nextora.workspace.tracker;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class PatchApplicationRequestReader {

    private static final Set<String> ALLOWED = Set.of("deadline", "notes", "submittedCvVersionId");

    private PatchApplicationRequestReader() {}

    static PatchApplicationRequest read(byte[] body, ObjectMapper mapper) {
        if (body == null || body.length == 0) {
            return new PatchApplicationRequest(
                    JsonOptional.absent(), JsonOptional.absent(), JsonOptional.absent());
        }
        JsonNode root = mapper.readTree(body);
        List<FieldError> errors = new ArrayList<>();
        root.propertyNames().forEach(
                name -> {
                    if (!ALLOWED.contains(name)) {
                        errors.add(new FieldError(name, "READ_ONLY"));
                    }
                });
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
        return new PatchApplicationRequest(
                text(root, "deadline"), text(root, "notes"), uuid(root, "submittedCvVersionId"));
    }

    private static JsonOptional<String> text(JsonNode root, String name) {
        JsonNode node = root.get(name);
        if (node == null || node.isMissingNode()) {
            return JsonOptional.absent();
        }
        if (node.isNull()) {
            return JsonOptional.ofNull();
        }
        return JsonOptional.of(node.asString());
    }

    private static JsonOptional<UUID> uuid(JsonNode root, String name) {
        JsonNode node = root.get(name);
        if (node == null || node.isMissingNode()) return JsonOptional.absent();
        if (node.isNull()) return JsonOptional.ofNull();
        try {
            if (!node.isString()) throw new IllegalArgumentException();
            String value = node.asString();
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return JsonOptional.of(id);
        } catch (IllegalArgumentException e) {
            throw new ValidationFailure(List.of(new FieldError(name, "INVALID_UUID")));
        }
    }
}
