package com.nextora.workspace.matching;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.evidence.ConfirmedSnapshot;
import com.nextora.workspace.evidence.EvidenceService;
import com.nextora.workspace.job.JobDtos.Job;
import com.nextora.workspace.job.JobDtos.JobAssessmentSnapshot;
import com.nextora.workspace.job.JobDtos.JobRequirementView;
import com.nextora.workspace.job.JobDtos.RequirementsSnapshot;
import com.nextora.workspace.job.JobService;
import com.nextora.workspace.llm.FitActionMetadata;
import com.nextora.workspace.llm.FitDraft;
import com.nextora.workspace.llm.FitSource;
import com.nextora.workspace.llm.LlmGateway;
import com.nextora.workspace.llm.TaskAction;
import com.nextora.workspace.llm.TaskAdmission;
import com.nextora.workspace.llm.TaskResult;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.nextora.workspace.matching.MatchDtos.EvidenceFitRefreshResult;
import static com.nextora.workspace.matching.MatchDtos.FitInputRevision;
import static com.nextora.workspace.matching.MatchDtos.FitMappingView;
import static com.nextora.workspace.matching.MatchDtos.FitPreviousView;
import static com.nextora.workspace.matching.MatchDtos.FitSummaryView;
import static com.nextora.workspace.matching.MatchDtos.FitView;

@Service
public class EvidenceFitService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final JobService jobService;
    private final EvidenceService evidenceService;
    private final LlmGateway gateway;
    private final EvidenceFitRepository repository;
    private final Clock clock;
    private final ObjectMapper json;

    public EvidenceFitService(
            CurrentUser currentUser,
            OwnerWorkGate ownerWorkGate,
            JobService jobService,
            EvidenceService evidenceService,
            LlmGateway gateway,
            EvidenceFitRepository repository,
            Clock clock,
            ObjectMapper json) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.jobService = jobService;
        this.evidenceService = evidenceService;
        this.gateway = gateway;
        this.repository = repository;
        this.clock = clock;
        this.json = json;
    }

    public EvidenceFitRefreshResult refresh(UUID jobId, UUID actionId, String confirmationToken, String sessionId) {
        UUID owner = currentUser.userId();
        // Local ownership preflight; no reservation and no provider work outside the gateway's action.
        ownerWorkGate.inOwnerTransaction(() -> {
            jobService.find(jobId);
            return null;
        });

        AtomicReference<Snapshot> current = new AtomicReference<>();
        TaskResult result = gateway.mapRequirements(
                new TaskAction(jobId, actionId, confirmationToken, sessionId),
                () -> {
                    Snapshot cached = current.get();
                    if (cached != null) return cached.admission();
                    Snapshot admitted = admit(owner, jobId, actionId);
                    current.set(admitted);
                    return admitted.admission();
                },
                draft -> publish(owner, jobId, actionId, current.get(), draft));

        FitView fit = ownerWorkGate.inOwnerTransaction(() -> {
            Job job = jobService.find(jobId);
            var presence = evidenceService.confirmedPresence();
            return view(job, presence);
        });
        Snapshot snapshot = current.get();
        if ("discarded".equals(result.disposition())) {
            if ("unable_to_assess".equals(fit.state()) && "FIT_INTERRUPTED".equals(fit.reasonCode())) {
                return new EvidenceFitRefreshResult(result.callId(), "interrupted", result.replayed(), fit);
            }
            FitInputRevision attemptedPair = snapshot == null ? null : snapshot.pair();
            long attemptedSequence = snapshot == null ? -1 : snapshot.sequence();
            if (attemptedPair == null) {
                EvidenceFitRepository.Attempt attempt =
                        repository.findAttemptByAction(owner, jobId, actionId).orElse(null);
                if (attempt != null) {
                    attemptedPair = pairOf(attempt);
                    attemptedSequence = attempt.sequence();
                }
            }
            if (attemptedPair != null) {
                if (!attemptedPair.equals(fit.inputRevision())) {
                    throw new ConflictException("FIT_INPUTS_CHANGED");
                }
                if (fit.refreshSequence() > attemptedSequence) {
                    throw new ConflictException("FIT_SUPERSEDED");
                }
            }
            throw new ConflictException("FIT_INPUTS_CHANGED");
        }
        return new EvidenceFitRefreshResult(result.callId(), result.disposition(), result.replayed(), fit);
    }

    /** Read-only projection, called inside the caller's owner-guarded transaction. */
    public FitView view(Job job, EvidenceService.ConfirmedPresence presence) {
        UUID owner = currentUser.userId();
        List<EvidenceFitRepository.Attempt> attempts = repository.listAttempts(owner, job.id());
        Map<UUID, FitActionMetadata> metadata = metadataFor(attempts);
        FitInputRevision currentPair = new FitInputRevision(job.requirementsRevision(), presence.revision());
        Projection projection = project(
                attempts, metadata, currentPair, !job.requirements().isEmpty(), presence.present());
        return toView(projection);
    }

    /** Batched state-only summaries for Job lists; no per-Job queries. */
    public Map<UUID, FitSummaryView> summaries(
            List<JobAssessmentSnapshot> jobs, EvidenceService.ConfirmedPresence presence) {
        if (jobs.isEmpty()) return Map.of();
        List<EvidenceFitRepository.Attempt> allAttempts = repository.listAllAttempts(currentUser.userId());
        Map<UUID, List<EvidenceFitRepository.Attempt>> byJob = new HashMap<>();
        for (EvidenceFitRepository.Attempt attempt : allAttempts) {
            byJob.computeIfAbsent(attempt.jobId(), ignored -> new ArrayList<>()).add(attempt);
        }
        Map<UUID, FitActionMetadata> metadata = metadataFor(allAttempts);
        Map<UUID, FitSummaryView> summaries = new HashMap<>();
        for (JobAssessmentSnapshot job : jobs) {
            List<EvidenceFitRepository.Attempt> attempts = byJob.getOrDefault(job.summary().id(), List.of());
            FitInputRevision pair = new FitInputRevision(job.requirementsRevision(), presence.revision());
            Projection projection = project(
                    attempts, metadata, pair, job.hasRequirements(), presence.present());
            summaries.put(job.summary().id(), new FitSummaryView(summaryStateOf(projection)));
        }
        return summaries;
    }

    // A Job with nothing to compare is "missing_inputs" in lists, matching the Job page's "Not ready" wording.
    private static String summaryStateOf(Projection projection) {
        boolean missing = "FIT_REQUIREMENTS_MISSING".equals(projection.reasonCode())
                || "FIT_EVIDENCE_MISSING".equals(projection.reasonCode());
        return "unable_to_assess".equals(projection.state()) && missing ? "missing_inputs" : projection.state();
    }

    private Map<UUID, FitActionMetadata> metadataFor(List<EvidenceFitRepository.Attempt> attempts) {
        if (attempts.isEmpty()) return Map.of();
        List<UUID> actionIds = attempts.stream()
                .map(EvidenceFitRepository.Attempt::actionId)
                .distinct()
                .toList();
        return gateway.fitActionMetadata(actionIds);
    }

    private FitView toView(Projection projection) {
        List<FitMappingView> mappings = projection.mappingSource() == null
                ? List.of()
                : repository.readMappings(projection.mappingSource().mappingsJson());
        FitPreviousView previous = null;
        if (projection.previousSource() != null) {
            EvidenceFitRepository.Attempt attempt = projection.previousSource();
            previous = new FitPreviousView(
                    attempt.publishedAt(),
                    pairOf(attempt),
                    attempt.sequence(),
                    repository.readMappings(attempt.mappingsJson()));
        }
        return new FitView(
                projection.state(),
                projection.reasonCode(),
                projection.refreshing(),
                projection.inputRevision(),
                projection.refreshSequence(),
                projection.computedAt(),
                mappings,
                previous);
    }

    private Projection project(
            List<EvidenceFitRepository.Attempt> attempts,
            Map<UUID, FitActionMetadata> actionMetadata,
            FitInputRevision currentPair,
            boolean hasRequirements,
            boolean hasEvidence) {
        long maxSequence = attempts.stream().mapToLong(EvidenceFitRepository.Attempt::sequence).max().orElse(0);
        EvidenceFitRepository.Attempt latest = attempts.isEmpty() ? null : attempts.getLast();
        if (latest != null && pairOf(latest).equals(currentPair)) {
            String disposition = dispositionOf(actionMetadata, latest);
            if ("reserved".equals(disposition)) {
                return refreshingProjection(attempts, actionMetadata, currentPair, maxSequence, latest.sequence());
            }
            if ("failed".equals(disposition) || "interrupted".equals(disposition)) {
                String reason = "failed".equals(disposition) ? "FIT_PROVIDER_FAILED" : "FIT_INTERRUPTED";
                return new Projection(
                        "unable_to_assess", reason, false, currentPair, maxSequence, null, null,
                        previousUsable(attempts, currentPair, latest.sequence()));
            }
        }

        EvidenceFitRepository.Attempt currentPublished = null;
        for (EvidenceFitRepository.Attempt attempt : attempts) {
            if (attempt.publishedAt() != null && pairOf(attempt).equals(currentPair)) {
                currentPublished = attempt;
            }
        }
        if (currentPublished != null) {
            if (currentPublished.usable()) {
                return new Projection(
                        "current", null, false, currentPair, maxSequence,
                        currentPublished.publishedAt(), currentPublished, null);
            }
            return new Projection(
                    "unable_to_assess", "FIT_MAPPING_INVALID", false, currentPair, maxSequence,
                    currentPublished.publishedAt(), currentPublished, null);
        }

        EvidenceFitRepository.Attempt latestPublished = null;
        for (EvidenceFitRepository.Attempt attempt : attempts) {
            if (attempt.publishedAt() != null) latestPublished = attempt;
        }
        if (latestPublished != null) {
            boolean requirementsChanged =
                    latestPublished.jobRequirementsRevision() != currentPair.jobRequirementsRevision();
            boolean evidenceChanged =
                    latestPublished.confirmedEvidenceRevision() != currentPair.confirmedEvidenceRevision();
            if (requirementsChanged || evidenceChanged) {
                String reason = requirementsChanged && evidenceChanged
                        ? "FIT_INPUTS_CHANGED"
                        : requirementsChanged ? "FIT_REQUIREMENTS_CHANGED" : "FIT_EVIDENCE_CHANGED";
                return new Projection(
                        "stale", reason, false, currentPair, maxSequence, null, null, null);
            }
        }

        if (!hasRequirements) {
            return new Projection(
                    "unable_to_assess", "FIT_REQUIREMENTS_MISSING", false, currentPair, maxSequence,
                    null, null, null);
        }
        if (!hasEvidence) {
            return new Projection(
                    "unable_to_assess", "FIT_EVIDENCE_MISSING", false, currentPair, maxSequence,
                    null, null, null);
        }
        return new Projection("not_run", null, false, currentPair, maxSequence, null, null, null);
    }

    private static String dispositionOf(
            Map<UUID, FitActionMetadata> actionMetadata, EvidenceFitRepository.Attempt attempt) {
        FitActionMetadata meta = actionMetadata.get(attempt.actionId());
        return meta == null ? "discarded" : meta.disposition();
    }

    private Snapshot admit(UUID owner, UUID jobId, UUID actionId) {
        return ownerWorkGate.inOwnerTransaction(() -> {
            long epoch = ownerWorkGate.currentEpoch();
            RequirementsSnapshot requirements = jobService.requirementsSnapshot(jobId);
            ConfirmedSnapshot confirmed = evidenceService.confirmedSnapshot();
            if (requirements.requirements().isEmpty() || confirmed.items().isEmpty()) {
                throw new ConflictException("FIT_INPUTS_CHANGED");
            }
            FitInputRevision pair = new FitInputRevision(requirements.revision(), confirmed.revision());
            FitSource source = sourceOf(requirements.requirements(), confirmed.items());
            long sequence = repository.nextSequence(owner, jobId);
            String hash = sha256(json.writeValueAsString(source));
            repository.insertAdmitted(
                    owner, jobId, sequence, actionId,
                    pair.jobRequirementsRevision(), pair.confirmedEvidenceRevision(),
                    clock.instant(), hash);
            TaskAdmission<FitSource> admission = new TaskAdmission<>(
                    source,
                    new AdmissionRevision(pair, sequence),
                    () -> stillCurrent(owner, epoch, jobId, actionId, pair, sequence));
            return new Snapshot(source, sequence, pair, admission);
        });
    }

    private boolean publish(UUID owner, UUID jobId, UUID actionId, Snapshot snapshot, FitDraft draft) {
        if (snapshot == null || !snapshot.admission().stillCurrent().getAsBoolean()) return false;
        FitActionMetadata metadata = gateway.fitActionMetadata(List.of(actionId)).get(actionId);
        if (metadata == null || !jobId.equals(metadata.targetId())) return false;
        List<FitMappingView> mappings = FitMappingValidator.validate(snapshot.source(), draft);
        boolean usable = mappings.stream().anyMatch(row -> !"unable_to_assess".equals(row.support()));
        return repository.publish(
                owner, jobId, snapshot.sequence(), actionId,
                json.writeValueAsString(mappings), usable, metadata.latestCallId(), clock.instant());
    }

    private boolean stillCurrent(UUID owner, long epoch, UUID jobId, UUID actionId,
                                 FitInputRevision pair, long sequence) {
        if (!owner.equals(currentUser.userId()) || ownerWorkGate.currentEpoch() != epoch) return false;
        RequirementsSnapshot requirements;
        try {
            requirements = jobService.requirementsSnapshot(jobId);
        } catch (ResourceNotFoundException e) {
            return false;
        }
        EvidenceService.ConfirmedPresence evidence = evidenceService.confirmedPresence();
        if (requirements.revision() != pair.jobRequirementsRevision()
                || evidence.revision() != pair.confirmedEvidenceRevision()) {
            return false;
        }
        return repository.isLatestAction(owner, jobId, sequence, actionId);
    }

    private Projection refreshingProjection(
            List<EvidenceFitRepository.Attempt> attempts,
            Map<UUID, FitActionMetadata> actionMetadata,
            FitInputRevision currentPair,
            long maxSequence,
            long inFlightSequence) {
        EvidenceFitRepository.Attempt previous = previousUsable(attempts, currentPair, inFlightSequence);
        EvidenceFitRepository.Attempt settled = null;
        String settledDisposition = null;
        for (EvidenceFitRepository.Attempt attempt : attempts) {
            if (attempt.sequence() >= inFlightSequence || !pairOf(attempt).equals(currentPair)) continue;
            String disposition = dispositionOf(actionMetadata, attempt);
            if ("reserved".equals(disposition) || "discarded".equals(disposition)) continue;
            if (attempt.publishedAt() != null || "failed".equals(disposition) || "interrupted".equals(disposition)) {
                settled = attempt;
                settledDisposition = disposition;
            }
        }
        if (settled == null) {
            return new Projection("not_run", null, true, currentPair, maxSequence, null, null, previous);
        }
        if ("failed".equals(settledDisposition) || "interrupted".equals(settledDisposition)) {
            String reason = "failed".equals(settledDisposition) ? "FIT_PROVIDER_FAILED" : "FIT_INTERRUPTED";
            return new Projection("unable_to_assess", reason, true, currentPair, maxSequence, null, null, previous);
        }
        if (settled.usable()) {
            return new Projection("not_run", null, true, currentPair, maxSequence, null, null, previous);
        }
        return new Projection(
                "unable_to_assess", "FIT_MAPPING_INVALID", true, currentPair, maxSequence,
                settled.publishedAt(), settled, previous);
    }

    private EvidenceFitRepository.Attempt previousUsable(
            List<EvidenceFitRepository.Attempt> attempts, FitInputRevision currentPair, long beforeSequence) {
        EvidenceFitRepository.Attempt previous = null;
        for (EvidenceFitRepository.Attempt attempt : attempts) {
            if (attempt.sequence() < beforeSequence && attempt.publishedAt() != null
                    && attempt.usable() && pairOf(attempt).equals(currentPair)) {
                previous = attempt;
            }
        }
        return previous;
    }

    private static FitSource sourceOf(List<JobRequirementView> requirements, List<FitSource.Claim> claims) {
        List<FitSource.Requirement> reqs = requirements.stream()
                .map(r -> new FitSource.Requirement(r.id(), r.text()))
                .sorted(Comparator.comparing(FitSource.Requirement::id))
                .toList();
        List<FitSource.Claim> evidence = claims.stream()
                .sorted(Comparator.comparing(FitSource.Claim::id))
                .toList();
        return new FitSource(reqs, evidence);
    }

    private static FitInputRevision pairOf(EvidenceFitRepository.Attempt attempt) {
        return new FitInputRevision(
                attempt.jobRequirementsRevision(), attempt.confirmedEvidenceRevision());
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record AdmissionRevision(FitInputRevision pair, long sequence) {}

    private record Projection(
            String state,
            String reasonCode,
            boolean refreshing,
            FitInputRevision inputRevision,
            long refreshSequence,
            Instant computedAt,
            EvidenceFitRepository.Attempt mappingSource,
            EvidenceFitRepository.Attempt previousSource) {}

    private record Snapshot(
            FitSource source,
            long sequence,
            FitInputRevision pair,
            TaskAdmission<FitSource> admission) {}
}
