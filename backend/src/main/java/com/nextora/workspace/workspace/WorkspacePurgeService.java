package com.nextora.workspace.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.IntentFingerprint;
import com.nextora.workspace.cv.CvService;
import com.nextora.workspace.evidence.EvidenceService;
import com.nextora.workspace.job.JobService;
import com.nextora.workspace.llm.LlmGateway;
import com.nextora.workspace.profile.ProfileService;
import com.nextora.workspace.tracker.ApplicationService;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class WorkspacePurgeService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate gate;
    private final WorkspacePurgeRepository repository;
    private final ConfirmationVerifier confirmations;
    private final CvService cvs;
    private final ApplicationService applications;
    private final EvidenceService evidence;
    private final JobService jobs;
    private final LlmGateway gateway;
    private final ProfileService profile;
    private final ApplicationEventPublisher events;
    private final AtomicBoolean sweeping = new AtomicBoolean();

    public WorkspacePurgeService(
            CurrentUser currentUser,
            OwnerWorkGate gate,
            WorkspacePurgeRepository repository,
            ConfirmationVerifier confirmations,
            CvService cvs,
            ApplicationService applications,
            EvidenceService evidence,
            JobService jobs,
            LlmGateway gateway,
            ProfileService profile,
            ApplicationEventPublisher events) {
        this.currentUser = currentUser;
        this.gate = gate;
        this.repository = repository;
        this.confirmations = confirmations;
        this.cvs = cvs;
        this.applications = applications;
        this.evidence = evidence;
        this.jobs = jobs;
        this.gateway = gateway;
        this.profile = profile;
        this.events = events;
    }

    public record DeletionAccepted() {}

    public WorkspaceDataController.DeletionStatus accept(UUID actionId, String token, String sessionId) {
        UUID owner = currentUser.userId();
        return gate.inOwnerTransaction(() -> {
            OwnerWorkGate.WorkspaceState state = gate.state();
            if (state.purgePending()) {
                throw new ConflictException("WORKSPACE_DELETION_PENDING");
            }
            boolean approved = confirmations.verify(
                    token,
                    sessionId,
                    owner,
                    "workspace_delete_all",
                    owner,
                    actionId,
                    IntentFingerprint.workspaceDelete(owner, actionId, state.generation()));
            if (!approved) {
                throw new ConflictException("CONFIRMATION_REQUIRED");
            }
            if (repository.begin(owner, state.generation()) != 1) {
                throw new ConflictException("WORKSPACE_CHANGED");
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cvs.cancelExports(owner);
                    confirmations.revokeAll(owner);
                    events.publishEvent(new DeletionAccepted());
                }
            });
            return new WorkspaceDataController.DeletionStatus(
                    "pending", Long.toString(state.generation() + 1));
        });
    }

    /** Sweep files outside the transaction, then clear all owned rows as one fenced transaction. */
    public boolean runPendingPurge(UUID owner, long generation) {
        if (!currentUser.userId().equals(owner) || !sweeping.compareAndSet(false, true)) return false;
        try {
            OwnerWorkGate.WorkspaceState state = gate.state();
            if (!state.purgePending() || state.generation() != generation) return false;
            if (!cvs.sweepOwnerFiles(owner)) return false;
            return gate.inPendingPurge(owner, generation, () -> {
                applications.deleteAllForOwner(owner);
                evidence.deleteAllForOwner(owner);
                cvs.deleteAllRowsForOwner(owner);
                jobs.deleteAllForOwner(owner);
                gateway.deleteAllForOwner(owner);
                profile.deleteAllForOwner(owner);
                if (repository.finish(owner, generation) != 1) {
                    throw new ConflictException("WORKSPACE_CHANGED");
                }
            });
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(WorkspacePurgeService.class).debug("WORKSPACE_PURGE_RETRY_NEEDED");
            return false;
        } finally {
            sweeping.set(false);
        }
    }
}
