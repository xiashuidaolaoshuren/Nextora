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
    private final ObjectMapper objectMapper;

    public JobController(JobService jobService, ObjectMapper objectMapper) {
        this.jobService = jobService;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public List<JobSummary> list() {
        return jobService.list();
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

    @PatchMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}")
    public Job patch(@PathVariable UUID id, @RequestBody byte[] body) {
        PatchJobRequest request = PatchJobRequestReader.read(body, objectMapper);
        return jobService.patch(id, request);
    }
}
