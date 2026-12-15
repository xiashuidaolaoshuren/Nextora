package com.nextora.workspace.evidence;

import java.util.UUID;

/** T9-B supplies an idempotent transaction participant; confirmed evidence is never removed here. */
@FunctionalInterface
public interface CvDerivedEvidenceCleanup {
    void deleteUnconfirmed(UUID owner, UUID cvVersionId);
}
