package com.nextora.workspace.common.approval;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ForbiddenInteractionException;
import com.nextora.workspace.common.api.RequestFailure;
import com.nextora.workspace.common.api.ValidationFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Local browser approval boundary. It issues short-lived grants for an explicit, allowlisted
 * purpose; it is not authentication and does not prove a human against an untrusted local process.
 */
@RestController
@RequestMapping("/api/v1/confirmations")
public class ConfirmationController {

    private static final String CSRF_ATTRIBUTE = "nextora.csrf";
    private static final Set<String> PURPOSES = Set.of("application_applied", "job_remove", "cv_delete");

    private final CurrentUser currentUser;
    private final ConfirmationStore store;
    private final OwnerWorkGate ownerWorkGate;
    private final ProviderDisclosure disclosure;
    private final SecureRandom random = new SecureRandom();

    public ConfirmationController(
            CurrentUser currentUser,
            ConfirmationStore store,
            OwnerWorkGate ownerWorkGate,
            ProviderDisclosure disclosure) {
        this.currentUser = currentUser;
        this.store = store;
        this.ownerWorkGate = ownerWorkGate;
        this.disclosure = disclosure;
    }

    @GetMapping("/session")
    public ResponseEntity<SessionResponse> session(
            @RequestHeader(value = "X-Nextora-Interaction", required = false) String interaction,
            HttpServletRequest request) {
        if (!"browser".equals(interaction)) {
            throw new ForbiddenInteractionException();
        }
        HttpSession session = request.getSession(true);
        String csrf = (String) session.getAttribute(CSRF_ATTRIBUTE);
        if (csrf == null) {
            byte[] raw = new byte[24];
            random.nextBytes(raw);
            csrf = HexFormat.of().formatHex(raw);
            session.setAttribute(CSRF_ATTRIBUTE, csrf);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.VARY, "Cookie")
                .body(new SessionResponse(csrf));
    }

    @PostMapping
    public ResponseEntity<Issued> issue(
            @RequestBody JsonNode body,
            @RequestHeader(value = "X-CSRF-Token", required = false) String csrf,
            HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null
                || csrf == null
                || !csrf.equals(session.getAttribute(CSRF_ATTRIBUTE))) {
            throw new ForbiddenInteractionException();
        }
        if (!isJson(request)) {
            throw new ForbiddenInteractionException();
        }

        String purpose = text(body, "purpose");
        UUID resourceId = uuid(body, "resourceId");
        UUID actionId = uuid(body, "actionId");
        JsonNode intent = body.get("intent");

        List<FieldError> errors = new ArrayList<>();
        boolean workspaceDelete = "workspace_delete_all".equals(purpose);
        if (purpose == null || (!PURPOSES.contains(purpose) && !workspaceDelete && !disclosure.isTask(purpose))) {
            errors.add(new FieldError("purpose", "UNSUPPORTED_VALUE"));
        }
        if (!workspaceDelete && resourceId == null) {
            errors.add(new FieldError("resourceId", "BLANK"));
        }
        if (actionId == null) {
            errors.add(new FieldError("actionId", "BLANK"));
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }

        return ownerWorkGate.inOwnerTransaction(() -> {
            UUID userId = currentUser.userId();
            UUID targetResourceId = resourceId;
            Long expectedRevision = null;
            String fingerprint;
            if (workspaceDelete) {
                GenerationIntent generationIntent = workspaceIntent(body, actionId, userId);
                targetResourceId = userId;
                fingerprint = IntentFingerprint.workspaceDelete(userId, actionId, generationIntent.generation());
            } else if (disclosure.isTask(purpose)) {
                if (!disclosure.available()) {
                    throw new RequestFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_UNAVAILABLE");
                }
                validateProviderIntent(body, intent, purpose);
                fingerprint = disclosure.providerTaskFingerprint(
                        purpose, targetResourceId, actionId, ownerWorkGate.currentEpoch());
            } else if ("application_applied".equals(purpose)) {
                if (!body.has("expectedRevision") || body.get("expectedRevision").isNull()) {
                    throw new ValidationFailure(List.of(new FieldError("expectedRevision", "BLANK")));
                }
                expectedRevision = body.get("expectedRevision").asLong();
                if (intent == null || !"applied".equals(text(intent, "toStatus"))) {
                    throw new ValidationFailure(List.of(new FieldError("intent.toStatus", "UNSUPPORTED_VALUE")));
                }
                fingerprint =
                        IntentFingerprint.applied(
                                targetResourceId, actionId, expectedRevision, text(intent, "note"));
            } else if ("cv_delete".equals(purpose)) {
                if (intent == null || !intent.isObject() || !intent.isEmpty() || body.hasNonNull("expectedRevision")) {
                    throw new ValidationFailure(List.of(new FieldError("intent", "EXPECTED_EMPTY_OBJECT")));
                }
                fingerprint = IntentFingerprint.cvDelete(targetResourceId, actionId);
            } else {
                fingerprint = IntentFingerprint.jobRemove(targetResourceId, actionId);
            }

            String token =
                    store.issue(
                            userId,
                            session.getId(),
                            purpose,
                            targetResourceId,
                            actionId,
                            expectedRevision,
                            fingerprint);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new Issued(token));
        });
    }

    private GenerationIntent workspaceIntent(JsonNode body, UUID actionId, UUID userId) {
        List<FieldError> errors = new ArrayList<>();
        if (!body.isObject() || !Set.of("purpose", "actionId", "intent").containsAll(body.propertyNames())) {
            errors.add(new FieldError("request", "UNSUPPORTED_VALUE"));
        }
        JsonNode intent = body.get("intent");
        if (intent == null || !intent.isObject()
                || intent.size() != 1 || !intent.has("generation")
                || !intent.get("generation").isString()) {
            errors.add(new FieldError("intent", "UNSUPPORTED_VALUE"));
        } else {
            String generation = intent.get("generation").asString();
            if (!generation.matches("0|[1-9][0-9]{0,18}")) {
                errors.add(new FieldError("intent.generation", "UNSUPPORTED_VALUE"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
        long generation;
        try {
            generation = Long.parseLong(intent.get("generation").asString());
        } catch (NumberFormatException e) {
            throw new ValidationFailure(List.of(new FieldError("intent.generation", "UNSUPPORTED_VALUE")));
        }
        if (ownerWorkGate.state().generation() != generation) {
            throw new ConflictException("WORKSPACE_CHANGED");
        }
        return new GenerationIntent(generation);
    }

    private record GenerationIntent(long generation) {}

    private void validateProviderIntent(JsonNode body, JsonNode intent, String purpose) {
        List<FieldError> errors = new ArrayList<>();
        if (!Set.of("purpose", "resourceId", "actionId", "intent", "expectedRevision").containsAll(body.propertyNames())) {
            errors.add(new FieldError("request", "UNSUPPORTED_VALUE"));
        }
        if (body.hasNonNull("expectedRevision")) {
            errors.add(new FieldError("expectedRevision", "UNSUPPORTED_VALUE"));
        }
        if (intent == null || !intent.isObject()) {
            errors.add(new FieldError("intent", "EXPECTED_OBJECT"));
        } else {
            Set<String> names = new HashSet<>();
            intent.propertyNames().forEach(names::add);
            if (!names.equals(Set.of("provider", "model", "disclosureVersion", "categories"))) {
                errors.add(new FieldError("intent", "UNSUPPORTED_VALUE"));
            }
            if (!disclosure.provider().equals(text(intent, "provider"))) {
                errors.add(new FieldError("intent.provider", "UNSUPPORTED_VALUE"));
            }
            if (!disclosure.model().equals(text(intent, "model"))) {
                errors.add(new FieldError("intent.model", "UNSUPPORTED_VALUE"));
            }
            JsonNode version = intent.get("disclosureVersion");
            if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()
                    || version.intValue() != ProviderDisclosure.VERSION) {
                errors.add(new FieldError("intent.disclosureVersion", "UNSUPPORTED_VALUE"));
            }
            if (!exactCategories(intent.get("categories"), disclosure.categories(purpose))) {
                errors.add(new FieldError("intent.categories", "UNSUPPORTED_VALUE"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
    }

    private static boolean exactCategories(JsonNode node, List<String> expected) {
        if (node == null || !node.isArray() || node.size() != expected.size()) {
            return false;
        }
        for (int i = 0; i < expected.size(); i++) {
            JsonNode item = node.get(i);
            if (item == null || !item.isString() || !expected.get(i).equals(item.asString())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isJson(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase().startsWith("application/json");
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static UUID uuid(JsonNode node, String name) {
        String value = text(node, name);
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public record SessionResponse(String csrfToken) {}

    public record Issued(String confirmationToken) {}
}
