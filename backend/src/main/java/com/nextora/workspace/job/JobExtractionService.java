package com.nextora.workspace.job;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.RequestFailure;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.llm.ExtractionDraft;
import com.nextora.workspace.llm.ExtractionSource;
import com.nextora.workspace.llm.LlmGateway;
import com.nextora.workspace.llm.TaskAction;
import com.nextora.workspace.llm.TaskAdmission;
import com.nextora.workspace.llm.TaskResult;
import com.nextora.workspace.job.JobDtos.Job;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.nextora.workspace.job.JobDtos.JobExtractionResult;

/** Owns explicit Job extraction admission, guarded publication and truthful response reads. */
@Service
public class JobExtractionService {
    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final JobRepository repository;
    private final LlmGateway gateway;

    public JobExtractionService(CurrentUser currentUser, OwnerWorkGate ownerWorkGate, JobRepository repository,
                                LlmGateway gateway) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.repository = repository;
        this.gateway = gateway;
    }

    public JobExtractionResult extract(UUID jobId, UUID actionId, String confirmationToken, String sessionId) {
        UUID owner = currentUser.userId();
        // Preflight is local and never reserves an action or contacts a provider.
        ownerWorkGate.inOwnerTransaction(() -> {
            Job job = repository.findFull(owner, jobId).orElseThrow(ResourceNotFoundException::new);
            if (job.sanitizedText() == null || job.sanitizedText().isBlank()) {
                throw new RequestFailure(HttpStatus.CONFLICT, "JOB_TEXT_UNAVAILABLE");
            }
            return null;
        });

        AtomicBoolean firstAdmission = new AtomicBoolean(true);
        AtomicReference<Snapshot> current = new AtomicReference<>();
        TaskResult result = gateway.extractJob(
                new TaskAction(jobId, actionId, confirmationToken, sessionId),
                () -> ownerWorkGate.inOwnerTransaction(() -> {
                    Job job = repository.findFull(owner, jobId).orElseThrow(ResourceNotFoundException::new);
                    if (job.sanitizedText() == null || job.sanitizedText().isBlank()) {
                        throw new RequestFailure(HttpStatus.CONFLICT, "JOB_TEXT_UNAVAILABLE");
                    }
                    if (firstAdmission.compareAndSet(true, false)) {
                        repository.setExtractionAction(owner, jobId, actionId);
                    } else if (!repository.isExtractionAction(owner, jobId, actionId)) {
                        throw new ConflictException("EXTRACTION_SUPERSEDED");
                    }
                    Snapshot snapshot = new Snapshot(job.rawText(), job.sanitizedText());
                    current.set(snapshot);
                    return new TaskAdmission<>(new ExtractionSource(snapshot.sanitized()),
                            snapshot.revision(),
                            () -> owner.equals(currentUser.userId())
                                    && repository.isExtractionAction(owner, jobId, actionId));
                }),
                draft -> publish(owner, jobId, actionId, current.get(), draft));

        if (!result.replayed()
                && ("failed".equals(result.disposition()) || "interrupted".equals(result.disposition()))) {
            ownerWorkGate.inOwnerTransaction(() -> repository.markExtractionNeedsReview(owner, jobId, actionId));
        }
        Job job = ownerWorkGate.inOwnerTransaction(() -> repository.findFull(owner, jobId).orElse(null));
        return new JobExtractionResult(result.callId(), result.disposition(), result.replayed(), job);
    }

    private boolean publish(UUID owner, UUID jobId, UUID actionId, Snapshot snapshot, ExtractionDraft draft) {
        if (snapshot == null || !owner.equals(currentUser.userId())
                || !repository.isExtractionAction(owner, jobId, actionId)) return false;
        Job latest = repository.findFull(owner, jobId).orElse(null);
        if (latest == null) return false;
        JobExtractionMerge.Result merged = JobExtractionMerge.merge(latest, draft);
        return repository.writeExtraction(owner, jobId, actionId, merged);
    }

    private record Snapshot(String raw, String sanitized) {
        String revision() { return Integer.toHexString(java.util.Objects.hash(raw, sanitized)); }
        @Override public String toString() { return "Snapshot[redacted]"; }
    }
}
