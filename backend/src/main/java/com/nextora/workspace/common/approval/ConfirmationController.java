package com.nextora.workspace.common.approval;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ForbiddenInteractionException;
import com.nextora.workspace.common.api.ValidationFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
    private final SecureRandom random = new SecureRandom();

    public ConfirmationController(CurrentUser currentUser, ConfirmationStore store) {
        this.currentUser = currentUser;
        this.store = store;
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
        if (purpose == null || !PURPOSES.contains(purpose)) {
            errors.add(new FieldError("purpose", "UNSUPPORTED_VALUE"));
        }
        if (resourceId == null) {
            errors.add(new FieldError("resourceId", "BLANK"));
        }
        if (actionId == null) {
            errors.add(new FieldError("actionId", "BLANK"));
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }

        UUID userId = currentUser.userId();
        Long expectedRevision = null;
        String fingerprint;
        if ("application_applied".equals(purpose)) {
            if (!body.has("expectedRevision") || body.get("expectedRevision").isNull()) {
                throw new ValidationFailure(List.of(new FieldError("expectedRevision", "BLANK")));
            }
            expectedRevision = body.get("expectedRevision").asLong();
            if (intent == null || !"applied".equals(text(intent, "toStatus"))) {
                throw new ValidationFailure(List.of(new FieldError("intent.toStatus", "UNSUPPORTED_VALUE")));
            }
            fingerprint =
                    IntentFingerprint.applied(
                            resourceId, actionId, expectedRevision, text(intent, "note"));
        } else if ("cv_delete".equals(purpose)) {
            if (intent == null || !intent.isObject() || !intent.isEmpty() || body.hasNonNull("expectedRevision")) {
                throw new ValidationFailure(List.of(new FieldError("intent", "EXPECTED_EMPTY_OBJECT")));
            }
            fingerprint = IntentFingerprint.cvDelete(resourceId, actionId);
        } else {
            fingerprint = IntentFingerprint.jobRemove(resourceId, actionId);
        }

        String token =
                store.issue(
                        userId,
                        session.getId(),
                        purpose,
                        resourceId,
                        actionId,
                        expectedRevision,
                        fingerprint);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Issued(token));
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
