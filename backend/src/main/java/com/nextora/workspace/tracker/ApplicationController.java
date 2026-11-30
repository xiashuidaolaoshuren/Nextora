package com.nextora.workspace.tracker;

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

import static com.nextora.workspace.tracker.ApplicationDtos.ApplicationEventView;
import static com.nextora.workspace.tracker.ApplicationDtos.ApplicationView;
import static com.nextora.workspace.tracker.ApplicationDtos.CreateApplicationRequest;

@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {

    private final ApplicationService applications;
    private final StatusActionService statusActions;
    private final ObjectMapper objectMapper;

    public ApplicationController(
            ApplicationService applications, StatusActionService statusActions, ObjectMapper objectMapper) {
        this.applications = applications;
        this.statusActions = statusActions;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApplicationView create(@RequestBody CreateApplicationRequest request) {
        return applications.create(request);
    }

    @GetMapping
    public List<ApplicationView> list(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String status,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String sort) {
        return applications.list(status, "deadline_desc".equals(sort));
    }

    @GetMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}")
    public ApplicationView get(@PathVariable UUID id) {
        return applications.find(id);
    }

    @PatchMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}")
    public ApplicationView patch(@PathVariable UUID id, @RequestBody byte[] body) {
        return applications.patch(id, PatchApplicationRequestReader.read(body, objectMapper));
    }

    @PostMapping("/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}/status-actions")
    public StatusActionResult statusAction(
            @PathVariable UUID id, @RequestBody StatusAction action, jakarta.servlet.http.HttpServletRequest request) {
        var session = request.getSession(false);
        return statusActions.apply(id, action, session == null ? null : session.getId());
    }

    @GetMapping("/{id}/events")
    public List<ApplicationEventView> events(@PathVariable UUID id) {
        return applications.events(id);
    }
}
