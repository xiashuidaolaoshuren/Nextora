package com.nextora.workspace.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
public class SpaFallbackController {

    private final SpaShell shell;

    public SpaFallbackController(SpaShell shell) {
        this.shell = shell;
    }

    @GetMapping({"/", "/jobs/**", "/applications/**", "/evidence/**", "/cvs/**", "/profile/**", "/settings/**"})
    public ResponseEntity<String> spa() throws IOException {
        return shell.html()
                .map(html -> ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).build());
    }
}
