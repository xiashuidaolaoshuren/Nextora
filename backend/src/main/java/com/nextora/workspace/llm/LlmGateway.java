package com.nextora.workspace.llm;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.RequestFailure;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.ProviderDisclosure;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

@Component
public class LlmGateway {

    private final ProviderDisclosure disclosure;
    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final ConfirmationVerifier confirmations;
    private final LlmActionRepository actions;
    private final ObjectProvider<TaskProvider> providers;
    private final tools.jackson.databind.ObjectMapper json;
    private final TaskTemplates templates;

    public LlmGateway(
            ProviderDisclosure disclosure,
            CurrentUser currentUser,
            OwnerWorkGate ownerWorkGate,
            ConfirmationVerifier confirmations,
            LlmActionRepository actions,
            ObjectProvider<TaskProvider> providers, tools.jackson.databind.ObjectMapper json, TaskTemplates templates) {
        this.disclosure = disclosure;
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.confirmations = confirmations;
        this.actions = actions;
        this.providers = providers;
        this.json = json;
        this.templates = templates;
    }

    public ModelStatus availability() {
        if (!disclosure.available()) {
            return ModelStatus.unavailable();
        }
        return new ModelStatus(true, disclosure.provider(), disclosure.model());
    }

    public List<LlmCallLog> callLog() {
        return ownerWorkGate.inOwnerTransaction(() -> actions.callLog(currentUser.userId()));
    }

    public void deleteAllForOwner(UUID owner) {
        if (!currentUser.userId().equals(owner)) {
            throw new com.nextora.workspace.common.api.ResourceNotFoundException();
        }
        actions.deleteAll(owner);
    }

    public Map<UUID, FitActionMetadata> fitActionMetadata(Collection<UUID> actionIds) {
        return ownerWorkGate.inOwnerTransaction(() -> actions.fitActionMetadata(currentUser.userId(), actionIds));
    }

    public TaskResult extractJob(TaskAction action, Supplier<TaskAdmission<ExtractionSource>> admit,
                                 Function<ExtractionDraft, Boolean> publish) {
        return execute("extract_job", action, admit, ExtractionSource::text, ExtractionDraft.class, publish);
    }

    public TaskResult suggestEvidence(TaskAction action, Supplier<TaskAdmission<SuggestionSource>> admit,
                                      Function<SuggestionDraft, Boolean> publish) {
        return execute("suggest_evidence", action, admit, SuggestionSource::text, SuggestionDraft.class, publish);
    }

    public TaskResult mapRequirements(TaskAction action, Supplier<TaskAdmission<FitSource>> admit,
                                      Function<FitDraft, Boolean> publish) {
        return execute("map_requirements", action, admit, json::writeValueAsString, FitDraft.class, publish);
    }

    private <I, T> TaskResult execute(String purpose, TaskAction action, Supplier<TaskAdmission<I>> admit,
                                      Function<I, String> project, Class<T> outputType, Function<T, Boolean> publish) {
        if (!disclosure.available()) {
            throw new RequestFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_UNAVAILABLE");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Provider tasks must start outside a transaction");
        }
        Attempt attempt = ownerWorkGate.inOwnerTransaction(() -> reserve(purpose, action));
        if (attempt.replay() != null) return attempt.replay();
        confirmations.consume(action.confirmationToken());
        UUID owner = currentUser.userId();
        var budget = new AttemptBudget(System::nanoTime, Thread::sleep);
        UUID callId = null;
        String originalSource = null;
        Object originalRevision = null;
        for (int ordinal = 1; ordinal <= AttemptBudget.MAX_ATTEMPTS; ordinal++) {
            if (budget.timeout().isZero()) break;
            if (!ownerWorkGate.inAttemptTransaction(() -> stillReserved(owner, attempt)).orElse(false)) {
                return discardedByReset();
            }
            TaskAdmission<I> admission;
            try {
                admission = admit.get();
            } catch (ResourceNotFoundException | ConflictException e) {
                TaskResult discarded = end(owner, attempt, callId, "discarded");
                if (ordinal == 1) throw e;
                return discarded;
            }
            String source = project.apply(admission.input());
            if (ordinal == 1) {
                originalSource = source;
                originalRevision = admission.revision();
            } else if (!java.util.Objects.equals(originalSource, source) || !originalRevision.equals(admission.revision())) {
                return end(owner, attempt, callId, "discarded");
            }
            int sequence = ordinal;
            UUID id = ownerWorkGate.inAttemptTransaction(() -> stillReserved(owner, attempt)
                            && admission.stillCurrent().getAsBoolean()
                    ? actions.startAttempt(owner, attempt.actionRowId(), purpose,
                            disclosure.provider(), disclosure.model(), sequence)
                    : null).orElse(null);
            if (id == null) return end(owner, attempt, callId, "discarded");
            callId = id;
            long start = System.nanoTime();
            try {
                var provider = providers.getObject();
                var timeout = budget.timeout();
                if (timeout.isZero()) throw new TaskProvider.Failure(TaskProvider.ErrorKind.TIMEOUT);
                var reply = provider.complete(purpose, source, timeout);
                T draft;
                try {
                    draft = templates.decode(purpose, reply.text(), outputType);
                } catch (TaskTemplates.InvalidReply e) {
                    throw new TaskProvider.Failure(TaskProvider.ErrorKind.INVALID_OUTPUT, Duration.ZERO,
                            reply.inputTokens(), reply.outputTokens());
                }
                long latency = (System.nanoTime() - start) / 1_000_000;
                try {
                    var publishedResult = ownerWorkGate.inAttemptTransaction(() -> {
                        if (!stillReserved(owner, attempt)) return discardedByReset();
                        boolean published;
                        try {
                            published = admission.stillCurrent().getAsBoolean() && Boolean.TRUE.equals(publish.apply(draft));
                        } catch (RuntimeException e) {
                            throw new PublicationFailed();
                        }
                        String disposition = published ? "completed" : "discarded";
                        actions.finishAttempt(owner, id, reply.inputTokens(), reply.outputTokens(), latency, disposition, null);
                        actions.finishAction(owner, attempt.actionRowId(), disposition);
                        return new TaskResult(id, disposition, false);
                    });
                    return publishedResult.orElseGet(LlmGateway::discardedByReset);
                } catch (RuntimeException e) {
                    return ownerWorkGate.inAttemptTransaction(() -> {
                        if (!stillReserved(owner, attempt)) return discardedByReset();
                        actions.finishAttempt(owner, id, reply.inputTokens(), reply.outputTokens(), latency,
                                "failed", "PUBLICATION_FAILED");
                        actions.finishAction(owner, attempt.actionRowId(), "failed");
                        return new TaskResult(id, "failed", false);
                    }).orElseGet(LlmGateway::discardedByReset);
                }
            } catch (TaskProvider.Failure failure) {
                long latency = (System.nanoTime() - start) / 1_000_000;
                boolean saved = ownerWorkGate.inAttemptTransaction(() -> {
                    if (!stillReserved(owner, attempt)) return false;
                    actions.finishAttempt(owner, id, failure.inputTokens, failure.outputTokens, latency,
                            "failed", failure.kind.name());
                    return true;
                }).orElse(false);
                if (!saved) return discardedByReset();
                if (!budget.awaitRetry(ordinal, failure)) break;
            }
        }
        return end(owner, attempt, callId, "failed");
    }

    private TaskResult end(UUID owner, Attempt attempt, UUID callId, String disposition) {
        return ownerWorkGate.inAttemptTransaction(() -> {
            if (!stillReserved(owner, attempt)) return discardedByReset();
            actions.finishAction(owner, attempt.actionRowId(), disposition);
            return new TaskResult(callId, disposition, false);
        }).orElseGet(LlmGateway::discardedByReset);
    }

    private boolean stillReserved(UUID owner, Attempt attempt) {
        return owner.equals(currentUser.userId()) && ownerWorkGate.currentEpoch() == attempt.epoch()
                && actions.isReserved(owner, attempt.actionRowId(), attempt.epoch());
    }

    private static TaskResult discardedByReset() {
        return new TaskResult(null, "discarded", false);
    }

    private Attempt reserve(String purpose, TaskAction action) {
        UUID owner = currentUser.userId();
        long epoch = ownerWorkGate.currentEpoch();
        String fingerprint = disclosure.providerTaskFingerprint(
                purpose, action.targetId(), action.actionId(), epoch);
        var existing = actions.find(owner, purpose, action.actionId());
        if (existing.isPresent()) {
            var reserved = existing.get();
            if (!reserved.targetId().equals(action.targetId()) || !reserved.fingerprint().equals(fingerprint)) {
                throw new ConflictException("ACTION_ID_CONFLICT");
            }
            if ("reserved".equals(reserved.disposition())) throw new ConflictException("ACTION_IN_PROGRESS");
            return new Attempt(null, epoch, new TaskResult(actions.latestCallId(owner, reserved.id()),
                    reserved.disposition(), true));
        }
        if (!confirmations.verify(
                action.confirmationToken(),
                action.sessionId(),
                owner,
                purpose,
                action.targetId(),
                action.actionId(),
                fingerprint)) {
            throw new ConflictException("CONFIRMATION_REQUIRED");
        }
        UUID id = actions.reserve(owner, purpose, action.actionId(), action.targetId(), epoch, fingerprint);
        return new Attempt(id, epoch, null);
    }

    private record Attempt(UUID actionRowId, long epoch, TaskResult replay) {}
    private static final class PublicationFailed extends RuntimeException {}
}
