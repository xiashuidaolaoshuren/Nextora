package com.nextora.workspace.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** The browser shell's index.html, shared by the known-route controller and the 404 handler. */
@Component
public class SpaShell {

    private final Resource indexHtml;

    public SpaShell(@Value("${nextora.static-index}") Resource indexHtml) {
        this.indexHtml = indexHtml;
    }

    public Optional<String> html() throws IOException {
        if (!indexHtml.exists()) {
            return Optional.empty();
        }
        return Optional.of(StreamUtils.copyToString(indexHtml.getInputStream(), StandardCharsets.UTF_8));
    }
}
