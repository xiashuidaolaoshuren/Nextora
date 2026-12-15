package com.nextora.workspace.cv;

import java.time.Instant;
import java.util.UUID;

final class CvDtos {
    private CvDtos() {}

    sealed interface View permits Available, Pending, Deleted {}

    record Available(UUID id, String lifecycle, String fileName, String contentType, String label,
                     UUID parentVersionId, String extractionState, boolean isDefault,
                     Instant createdAt, Instant updatedAt) implements View {}

    record Pending(UUID id, String lifecycle) implements View {
        Pending(UUID id) { this(id, "deletion_pending"); }
    }

    record Deleted(UUID id, String lifecycle, Instant deletedAt) implements View {
        Deleted(UUID id, Instant deletedAt) { this(id, "deleted", deletedAt); }
    }
}
