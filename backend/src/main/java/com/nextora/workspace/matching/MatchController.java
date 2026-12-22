package com.nextora.workspace.matching;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ValidationFailure;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static com.nextora.workspace.matching.MatchDtos.*;

@RestController
@RequestMapping("/api/v1/jobs")
public class MatchController {

    private static final JsonMapper STRICT_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final MatchService matchService;
    private final EvidenceFitService evidenceFitService;

    public MatchController(MatchService matchService, EvidenceFitService evidenceFitService) {
        this.matchService = matchService;
        this.evidenceFitService = evidenceFitService;
    }

    @GetMapping
    public ResponseEntity<List<JobListEntry>> listJobs() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(matchService.listJobs());
    }

    @GetMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}/match")
    public ResponseEntity<MatchView> getJobMatch(@PathVariable UUID id) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(matchService.get(id));
    }

    @PostMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}/match/evidence-fit")
    public ResponseEntity<EvidenceFitRefreshResult> refreshEvidenceFit(
            @PathVariable UUID id,
            @RequestBody byte[] body,
            HttpServletRequest request) {
        UUID actionId;
        String confirmationToken;
        try {
            JsonNode root = body == null || body.length == 0 ? null : STRICT_JSON.readTree(body);
            if (root == null || !root.isObject() || root.size() != 2
                    || !root.has("actionId") || !root.has("confirmationToken")
                    || !root.get("actionId").isString() || !root.get("confirmationToken").isString()) {
                throw invalidRefreshRequest();
            }
            actionId = UUID.fromString(root.get("actionId").asString());
            confirmationToken = root.get("confirmationToken").asString();
            if (confirmationToken.isBlank()) throw invalidRefreshRequest();
        } catch (JacksonException | IllegalArgumentException e) {
            throw invalidRefreshRequest();
        }
        var session = request.getSession(false);
        EvidenceFitRefreshResult result = evidenceFitService.refresh(
                id, actionId, confirmationToken, session == null ? null : session.getId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    private static ValidationFailure invalidRefreshRequest() {
        return new ValidationFailure(List.of(new FieldError("body", "INVALID_EVIDENCE_FIT_REQUEST")));
    }
}
