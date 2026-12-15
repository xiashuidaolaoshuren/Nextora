package com.nextora.workspace.evidence;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.llm.LlmGateway;
import com.nextora.workspace.llm.SuggestionDraft;
import com.nextora.workspace.llm.SuggestionSource;
import com.nextora.workspace.llm.TaskAction;
import com.nextora.workspace.llm.TaskAdmission;
import com.nextora.workspace.llm.TaskResult;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/** Orchestrates the disclosed suggestion task without exposing the provider to the CV module. */
@Service
public class EvidenceSuggestionService {

    /** A CV-owned admission snapshot; {@code publish} runs the local write only if still available. */
    public record Source(String text, long revision, BooleanSupplier stillCurrent, Function<Runnable, Boolean> publish) {
        @Override public String toString() { return "Source[redacted]"; }
    }

    private final LlmGateway gateway;
    private final EvidenceRepository repository;
    private final CurrentUser currentUser;

    public EvidenceSuggestionService(LlmGateway gateway, EvidenceRepository repository, CurrentUser currentUser) {
        this.gateway = gateway;
        this.repository = repository;
        this.currentUser = currentUser;
    }

    public EvidenceSuggestionResult suggest(UUID cvVersionId, UUID actionId, String confirmationToken, String sessionId,
                                            Supplier<Source> admit) {
        var current = new AtomicReference<Source>();
        TaskResult result = gateway.suggestEvidence(
                new TaskAction(cvVersionId, actionId, confirmationToken, sessionId),
                () -> {
                    Source source = admit.get();
                    current.set(source);
                    return new TaskAdmission<>(new SuggestionSource(source.text()), source.revision(),
                            source.stillCurrent());
                },
                draft -> current.get().publish().apply(() -> saveSuggestions(currentUser.userId(), cvVersionId, draft)));
        return new EvidenceSuggestionResult(result.callId(), result.disposition(), result.replayed());
    }

    /** Validate the whole batch, then insert it. The publisher runs under the owner guard and CV check. */
    private boolean saveSuggestions(UUID owner, UUID cvVersionId, SuggestionDraft draft) {
        List<EvidenceDtos.CreateRequest> claims = draft.items().stream()
                .map(item -> new EvidenceDtos.CreateRequest(item.kind(), item.title(), item.description(),
                        item.organization(), item.startDate(), item.endDate()))
                .toList();
        claims.forEach(EvidenceValidation::validateCreate);
        for (EvidenceDtos.CreateRequest claim : claims) {
            repository.insert(owner, UUID.randomUUID(), claim, "cv_import", cvVersionId, "suggested");
        }
        return true;
    }
}
