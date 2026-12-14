package com.nextora.workspace.evidence;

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

@RestController
@RequestMapping("/api/v1/evidence")
public class EvidenceController {

    private final EvidenceService service;
    private final ObjectMapper objectMapper;

    public EvidenceController(EvidenceService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EvidenceDtos.Item create(@RequestBody byte[] body) {
        return service.create(EvidenceRequestReader.readCreate(body, objectMapper));
    }

    @GetMapping
    public List<EvidenceDtos.Item> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public EvidenceDtos.Item find(@PathVariable UUID id) {
        return service.find(id);
    }

    @PatchMapping("/{id}")
    public EvidenceDtos.Item patch(@PathVariable UUID id, @RequestBody byte[] body) {
        return service.patch(id, EvidenceRequestReader.readPatch(body, objectMapper));
    }

    @PostMapping("/{id}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void review(@PathVariable UUID id, @RequestBody byte[] body) {
        service.review(id, EvidenceRequestReader.readReview(body, objectMapper));
    }
}
