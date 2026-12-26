package com.nextora.workspace.workspace;

import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ValidationFailure;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workspace")
public class WorkspaceDataController {

    private final OwnerWorkGate gate;
    private final WorkspacePurgeService purge;
    private final WorkspaceExportService exports;
    private final WorkspaceZipDelivery delivery;

    public WorkspaceDataController(
            OwnerWorkGate gate,
            WorkspacePurgeService purge,
            WorkspaceExportService exports,
            WorkspaceZipDelivery delivery) {
        this.gate = gate;
        this.purge = purge;
        this.exports = exports;
        this.delivery = delivery;
    }

    @GetMapping("/export")
    public ResponseEntity<org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody> export(
            HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        WorkspaceExportService.PreparedExport prepared = exports.prepare();
        return ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.parseMediaType("application/zip"))
                .cacheControl(CacheControl.noStore())
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.attachment()
                                .filename("nextora-workspace-v1.zip").build().toString())
                .body(delivery.body(prepared, request, response));
    }

    @GetMapping("/delete-all")
    public ResponseEntity<DeletionStatus> deletionStatus() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status());
    }

    @PostMapping("/delete-all")
    public ResponseEntity<DeletionStatus> deleteAll(
            @RequestBody JsonNode body, HttpServletRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (!body.isObject() || !Set.of("actionId", "confirmationToken").containsAll(body.propertyNames())) {
            errors.add(new FieldError("request", "UNSUPPORTED_VALUE"));
        }
        UUID actionId = uuid(body.get("actionId"));
        if (actionId == null) {
            errors.add(new FieldError("actionId", "BLANK"));
        }
        JsonNode tokenNode = body.get("confirmationToken");
        if (tokenNode == null || !tokenNode.isString() || tokenNode.asString().isBlank()) {
            errors.add(new FieldError("confirmationToken", "BLANK"));
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
        var session = request.getSession(false);
        DeletionStatus accepted = purge.accept(
                actionId, tokenNode.asString(), session == null ? null : session.getId());
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .cacheControl(CacheControl.noStore())
                .body(accepted);
    }

    private DeletionStatus status() {
        OwnerWorkGate.WorkspaceState state = gate.state();
        return new DeletionStatus(state.purgePending() ? "pending" : "ready", Long.toString(state.generation()));
    }

    private static UUID uuid(JsonNode node) {
        if (node == null || !node.isString()) return null;
        try {
            return UUID.fromString(node.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public record DeletionStatus(String state, String generation) {}
}
