package com.nextora.workspace.cv;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.IntentFingerprint;
import com.nextora.workspace.evidence.CvDerivedEvidenceCleanup;
import com.nextora.workspace.evidence.CvEvidenceSourceClose;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.UUID;

@Service
class CvDeletionService {
    private final CurrentUser currentUser;
    private final OwnerWorkGate gate;
    private final CvRepository repository;
    private final ConfirmationVerifier confirmations;
    private final CvService cvs;
    private final ObjectProvider<CvDerivedEvidenceCleanup> evidenceCleanup;
    private final ObjectProvider<CvEvidenceSourceClose> evidenceClose;
    private final ApplicationEventPublisher events;

    CvDeletionService(CurrentUser currentUser, OwnerWorkGate gate, CvRepository repository,
                      ConfirmationVerifier confirmations, CvService cvs,
                      ObjectProvider<CvDerivedEvidenceCleanup> evidenceCleanup,
                      ObjectProvider<CvEvidenceSourceClose> evidenceClose,
                      ApplicationEventPublisher events) {
        this.currentUser = currentUser;
        this.gate = gate;
        this.repository = repository;
        this.confirmations = confirmations;
        this.cvs = cvs;
        this.evidenceCleanup = evidenceCleanup;
        this.evidenceClose = evidenceClose;
        this.events = events;
    }

    CvDtos.Pending begin(UUID cvId, UUID actionId, String token, String sessionId) {
        UUID owner = currentUser.userId();
        var pending = gate.inOwnerTransaction(() -> {
            String state = repository.lifecycle(owner, cvId).orElseThrow(ResourceNotFoundException::new);
            if (!"active".equals(state) && !"archived".equals(state)) throw new ConflictException("CV_UNAVAILABLE");
            if (!confirmations.verify(token, sessionId, owner, "cv_delete", cvId, actionId,
                    IntentFingerprint.cvDelete(cvId, actionId))) {
                throw new ConflictException("CONFIRMATION_REQUIRED");
            }
            repository.markPending(owner, cvId);
            evidenceClose.ifAvailable(hook -> hook.closeSource(owner, cvId));
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            cvs.cancelExportsContaining(owner, cvId);
                        }
                    });
            return new CvDtos.Pending(cvId);
        });
        confirmations.consume(token);
        events.publishEvent(new DeletionAccepted());
        return pending;
    }

    record DeletionAccepted() {}

    private record Cleanup(long workspaceEpoch, CvRepository.FileRef file) {}

    boolean cleanPending(UUID cvId) {
        UUID owner = currentUser.userId();
        try {
            var admitted = gate.inOwnerTransaction(() -> !isPending(owner, cvId) ? null
                    : new Cleanup(gate.currentEpoch(), repository.file(owner, cvId)));
            if (admitted == null || !cvs.removeOriginalIfIdle(owner, admitted.file())) return false;
            return gate.inOwnerTransaction(() -> {
                if (gate.currentEpoch() != admitted.workspaceEpoch() || !isPending(owner, cvId)
                        || !repository.file(owner, cvId).key().equals(admitted.file().key())) return false;
                evidenceCleanup.ifAvailable(hook -> hook.deleteUnconfirmed(owner, cvId));
                repository.finishDeletion(owner, cvId);
                return true;
            });
        } catch (IOException | RuntimeException e) {
            // Leave the durable pending state in place. Messages can contain filenames or SQL data.
            LoggerFactory.getLogger(CvDeletionService.class).debug("CV_CLEANUP_RETRY_NEEDED");
            return false;
        }
    }

    private boolean isPending(UUID owner, UUID id) {
        return repository.lifecycle(owner, id).filter("deletion_pending"::equals).isPresent();
    }
}
