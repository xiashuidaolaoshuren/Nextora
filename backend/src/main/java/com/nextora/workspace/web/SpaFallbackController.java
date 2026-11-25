package com.nextora.workspace.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
public class SpaFallbackController {

    private final Resource indexHtml;

    public SpaFallbackController(@Value("${nextora.static-index}") Resource indexHtml) {
        this.indexHtml = indexHtml;
    }

    @GetMapping({"/", "/jobs/**", "/applications/**", "/evidence/**", "/cvs/**", "/profile/**"})
    public ResponseEntity<String> spa() throws IOException {
        if (!indexHtml.exists()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        String html = StreamUtils.copyToString(indexHtml.getInputStream(), StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }
}
