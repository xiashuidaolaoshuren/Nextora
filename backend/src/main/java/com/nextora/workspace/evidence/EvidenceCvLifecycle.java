package com.nextora.workspace.evidence;

import org.springframework.stereotype.Component;

import java.util.UUID;

/** Bridges CV deletion into Evidence without exposing CV storage to this module. */
@Component
class EvidenceCvLifecycle implements CvEvidenceSourceClose, CvDerivedEvidenceCleanup {

    private final EvidenceService evidence;

    EvidenceCvLifecycle(EvidenceService evidence) {
        this.evidence = evidence;
    }

    @Override
    public void closeSource(UUID owner, UUID cvVersionId) {
        evidence.closeCvSource(owner, cvVersionId);
    }

    @Override
    public void deleteUnconfirmed(UUID owner, UUID cvVersionId) {
        evidence.deleteUnconfirmed(owner, cvVersionId);
    }
}
