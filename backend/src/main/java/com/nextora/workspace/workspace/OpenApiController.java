package com.nextora.workspace.workspace;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1")
public class OpenApiController {

    @GetMapping(value = "/openapi.yaml", produces = "application/yaml")
    public ResponseEntity<String> openApi() throws IOException {
        var resource = new ClassPathResource("static/openapi/openapi.yaml");
        if (!resource.exists()) {
            return ResponseEntity.notFound().build();
        }
        String body = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/yaml")).body(body);
    }
}
