package com.nextora.workspace.job;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static com.nextora.workspace.job.JobDtos.*;

@RestController
@RequestMapping("/api/v1/jobs")
public class JobController {

    private final JobService jobService;
    private final JobRemovalService jobRemoval;
    private final JobExtractionService jobExtraction;
    private final ObjectMapper objectMapper;

    public JobController(JobService jobService, JobRemovalService jobRemoval, JobExtractionService jobExtraction,
                         ObjectMapper objectMapper) {
        this.jobService = jobService;
        this.jobRemoval = jobRemoval;
        this.jobExtraction = jobExtraction;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateJobResult create(@RequestBody CreateJobRequest request) {
        return jobService.create(request);
    }

    @PostMapping("/duplicate-check")
    public DuplicateCheckResponse duplicateCheck(@RequestBody DuplicateCheckRequest request) {
        return jobService.duplicateCheck(request);
    }

    @GetMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}")
    public Job get(@PathVariable UUID id) {
        return jobService.find(id);
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}")
    public org.springframework.http.ResponseEntity<Void> remove(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestHeader("X-Action-Id") UUID actionId,
            @org.springframework.web.bind.annotation.RequestHeader(value = "X-Confirmation-Token", required = false)
                    String confirmationToken,
            jakarta.servlet.http.HttpServletRequest request) {
        var session = request.getSession(false);
        jobRemoval.remove(id, actionId, confirmationToken, session == null ? null : session.getId());
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    @PostMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}/extraction")
    public JobExtractionResult extract(
            @PathVariable UUID id,
            @RequestBody byte[] body,
            jakarta.servlet.http.HttpServletRequest request) {
        try {
            var root = objectMapper.readTree(body);
            if (root == null || !root.isObject() || root.size() != 2
                    || !root.has("actionId") || !root.has("confirmationToken")
                    || !root.get("actionId").isString() || !root.get("confirmationToken").isString()) {
                throw invalidExtractionRequest();
            }
            UUID actionId = UUID.fromString(root.get("actionId").asString());
            String token = root.get("confirmationToken").asString();
            if (token.isBlank()) throw invalidExtractionRequest();
            var session = request.getSession(false);
            return jobExtraction.extract(id, actionId, token, session == null ? null : session.getId());
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException e) {
            throw invalidExtractionRequest();
        }
    }

    private static com.nextora.workspace.common.api.ValidationFailure invalidExtractionRequest() {
        return new com.nextora.workspace.common.api.ValidationFailure(
                List.of(new com.nextora.workspace.common.api.FieldError("body", "INVALID_EXTRACTION_REQUEST")));
    }

    @PatchMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}")
    public Job patch(@PathVariable UUID id, @RequestBody byte[] body) {
        PatchJobRequest request = PatchJobRequestReader.read(body, objectMapper);
        return jobService.patch(id, request);
    }
}
