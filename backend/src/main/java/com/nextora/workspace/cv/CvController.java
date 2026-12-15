package com.nextora.workspace.cv;

import com.nextora.workspace.common.api.JsonOptional;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/cv-versions")
class CvController {
    private static final Set<String> UPLOAD_PARAMETERS = Set.of("label", "parentVersionId");
    private final CvService cvs;
    private final CvDeletionService deletion;

    CvController(CvService cvs, CvDeletionService deletion) {
        this.cvs = cvs;
        this.deletion = deletion;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    CvDtos.Available upload(MultipartHttpServletRequest request) {
        var files = request.getMultiFileMap();
        if (files.size() != 1 || request.getFiles("file").size() != 1) {
            throw CvService.invalid("file", "EXPECTED_SINGLE_FILE");
        }
        if (request.getQueryString() != null || request.getParameterMap().entrySet().stream()
                .anyMatch(e -> !UPLOAD_PARAMETERS.contains(e.getKey()) || e.getValue().length != 1)) {
            throw CvService.invalid("file", "INVALID_MULTIPART");
        }
        String parent = request.getParameter("parentVersionId");
        UUID parentId = parent == null ? null : uuid(parent, "parentVersionId");
        return cvs.upload(request.getFile("file"), validLabel(request.getParameter("label")), parentId);
    }

    @GetMapping
    List<CvDtos.View> list() {
        return cvs.list();
    }

    @GetMapping("/{id}")
    CvDtos.View find(@PathVariable UUID id) {
        return cvs.find(id);
    }

    @PatchMapping("/{id}")
    CvDtos.Available patch(@PathVariable UUID id,
                           @RequestBody JsonNode body) {
        if (!body.isObject()) throw CvService.invalid("body", "EXPECTED_OBJECT");
        for (String field : body.propertyNames()) {
            if (!Set.of("label", "archived").contains(field)) throw CvService.invalid(field, "READ_ONLY");
        }
        var value = body.get("label");
        JsonOptional<String> label;
        if (value == null) label = JsonOptional.absent();
        else if (value.isNull()) label = JsonOptional.ofNull();
        else if (value.isString()) label = JsonOptional.of(validLabel(value.asString()));
        else throw CvService.invalid("label", "EXPECTED_STRING");
        var archived = body.get("archived");
        if (archived != null && !archived.isBoolean()) throw CvService.invalid("archived", "EXPECTED_BOOLEAN");
        return cvs.patch(id, label, archived == null ? null : archived.asBoolean());
    }

    @PutMapping("/default")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setDefault(@RequestBody JsonNode body) {
        var value = body.isObject() ? body.get("cvVersionId") : null;
        if (value == null || body.propertyNames().size() != 1 || !(value.isNull() || value.isString())) {
            throw CvService.invalid("cvVersionId", "EXPECTED_NULL_OR_UUID");
        }
        cvs.setDefault(value.isNull() ? null : uuid(value.asString(), "cvVersionId"));
    }

    private static String validLabel(String label) {
        if (label == null || label.isBlank()) return null;
        if (label.length() > 160 || label.codePoints().anyMatch(Character::isISOControl)) {
            throw CvService.invalid("label", "INVALID_LABEL");
        }
        return label;
    }

    @GetMapping("/{id}/content")
    void content(@PathVariable UUID id,
                 HttpServletResponse response) throws IOException {
        try (var download = cvs.download(id)) {
            response.setContentType(download.ref.mediaType());
            response.setHeader("Content-Disposition", ContentDisposition.attachment()
                    .filename(download.ref.name(), StandardCharsets.UTF_8).build().toString());
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLength(download.bytes.length);
            response.getOutputStream().write(download.bytes);
        }
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    CvDtos.Pending delete(@PathVariable UUID id,
                           @RequestHeader(value="X-Action-Id", required=false) String action,
                           @RequestHeader(value="X-Confirmation-Token", required=false) String token,
                           HttpServletRequest request) {
        if (action == null) throw CvService.invalid("X-Action-Id", "BLANK");
        var session = request.getSession(false);
        return deletion.begin(id, uuid(action, "X-Action-Id"), token, session == null ? null : session.getId());
    }

    private static UUID uuid(String value, String field) {
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException e) {
            throw CvService.invalid(field, "INVALID_UUID");
        }
    }
}
