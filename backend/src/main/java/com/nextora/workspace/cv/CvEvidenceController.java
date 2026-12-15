package com.nextora.workspace.cv;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ValidationFailure;
import com.nextora.workspace.evidence.EvidenceSuggestionResult;
import com.nextora.workspace.evidence.EvidenceSuggestionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/v1/cv-versions")
class CvEvidenceController {

    private static final Set<String> FIELDS = Set.of("actionId", "confirmationToken");

    private final CvService cvs;
    private final EvidenceSuggestionService suggestions;
    private final ObjectMapper objectMapper;

    CvEvidenceController(CvService cvs, EvidenceSuggestionService suggestions, ObjectMapper objectMapper) {
        this.cvs = cvs;
        this.suggestions = suggestions;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/{id}/evidence-suggestions", consumes = MediaType.APPLICATION_JSON_VALUE)
    EvidenceSuggestionResult suggest(@PathVariable UUID id, @RequestBody byte[] body, HttpServletRequest request) {
        Request parsed = read(body);
        var session = request.getSession(false);
        Supplier<EvidenceSuggestionService.Source> admit = () -> cvs.withSuggestionAdmission(id, source ->
                new EvidenceSuggestionService.Source(source.text(), source.epoch(),
                        () -> cvs.publishIfAvailable(source, () -> {}),
                        write -> cvs.publishIfAvailable(source, write)));
        return suggestions.suggest(id, parsed.actionId(), parsed.token(),
                session == null ? null : session.getId(), admit);
    }

    private Request read(byte[] body) {
        JsonNode root;
        try {
            root = body == null || body.length == 0 ? null : objectMapper.readTree(body);
        } catch (Exception e) {
            throw new ValidationFailure(List.of(new FieldError("body", "INVALID_JSON")));
        }
        if (root == null || !root.isObject()) {
            throw new ValidationFailure(List.of(new FieldError("body", "EXPECTED_OBJECT")));
        }
        List<FieldError> errors = new ArrayList<>();
        root.propertyNames().forEach(name -> {
            if (!FIELDS.contains(name)) errors.add(new FieldError(name, "READ_ONLY"));
        });
        UUID actionId = uuid(root.get("actionId"), "actionId", errors);
        String token = text(root.get("confirmationToken"), "confirmationToken", errors);
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
        return new Request(actionId, token);
    }

    private static UUID uuid(JsonNode node, String field, List<FieldError> errors) {
        if (node == null || !node.isString()) {
            errors.add(new FieldError(field, "MISSING"));
            return null;
        }
        try {
            UUID id = UUID.fromString(node.asString());
            if (!id.toString().equalsIgnoreCase(node.asString())) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException e) {
            errors.add(new FieldError(field, "INVALID_UUID"));
            return null;
        }
    }

    private static String text(JsonNode node, String field, List<FieldError> errors) {
        if (node == null || !node.isString() || node.asString().isBlank()) {
            errors.add(new FieldError(field, "MISSING"));
            return null;
        }
        return node.asString();
    }

    private record Request(UUID actionId, String token) {}
}
