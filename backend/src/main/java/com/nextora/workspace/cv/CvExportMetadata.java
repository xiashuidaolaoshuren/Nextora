package com.nextora.workspace.cv;

import java.time.Instant;
import java.util.UUID;

/** Portable CV metadata for export; never contains storage keys, epochs, or paths. */
@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public record CvExportMetadata(
        UUID id,
        String lifecycle,
        String fileName,
        String contentType,
        String label,
        UUID parentVersionId,
        String extractionState,
        String extractedText,
        Boolean isDefault,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt,
        String fileEntry) {}
