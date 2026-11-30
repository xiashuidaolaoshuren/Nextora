package com.nextora.workspace.job;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.IntentFingerprint;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class JobRemovalService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final JobRepository repository;
    private final ConfirmationVerifier confirmations;

    public JobRemovalService(
            CurrentUser currentUser,
            OwnerWorkGate ownerWorkGate,
            JobRepository repository,
            ConfirmationVerifier confirmations) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.repository = repository;
        this.confirmations = confirmations;
    }

    public void remove(UUID jobId, UUID actionId, String confirmationToken, String sessionId) {
        UUID userId = currentUser.userId();
        ownerWorkGate.inOwnerTransaction(() -> {
            repository
                    .findSummary(userId, jobId)
                    .orElseThrow(ResourceNotFoundException::new);
            boolean approved =
                    confirmations.verify(
                            confirmationToken,
                            sessionId,
                            userId,
                            "job_remove",
                            jobId,
                            actionId,
                            IntentFingerprint.jobRemove(jobId, actionId));
            if (!approved) {
                throw new ConflictException("CONFIRMATION_REQUIRED");
            }
            repository.deleteOwned(userId, jobId);
            confirmations.consume(confirmationToken);
            return null;
        });
    }
}
