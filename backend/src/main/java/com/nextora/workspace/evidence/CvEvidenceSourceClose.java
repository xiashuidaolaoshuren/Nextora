package com.nextora.workspace.evidence;

import java.util.UUID;

/** T9-B closes CV-derived evidence at deletion acceptance, in the caller's transaction. */
@FunctionalInterface
public interface CvEvidenceSourceClose {
    void closeSource(UUID owner, UUID cvVersionId);
}
