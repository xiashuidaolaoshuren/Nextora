package com.nextora.workspace.evidence;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.api.ValidationFailure;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class EvidenceService {

    private final CurrentUser currentUser;
    private final OwnerWorkGate gate;
    private final EvidenceRepository repository;

    public EvidenceService(CurrentUser currentUser, OwnerWorkGate gate, EvidenceRepository repository) {
        this.currentUser = currentUser;
        this.gate = gate;
        this.repository = repository;
    }

    public EvidenceDtos.Item create(EvidenceDtos.CreateRequest request) {
        EvidenceValidation.validateCreate(request);
        UUID owner = currentUser.userId();
        UUID id = UUID.randomUUID();
        return gate.inOwnerTransaction(() -> {
            EvidenceDtos.Item item = repository.insert(owner, id, request, "manual", null, "confirmed");
            repository.bumpConfirmedRevision(owner);
            return item;
        });
    }

    public List<EvidenceDtos.Item> list() {
        return gate.inOwnerTransaction(() -> repository.listVisible(currentUser.userId()));
    }

    /** Called by CV deletion inside its owner transaction; idempotent. */
    public void closeCvSource(UUID owner, UUID cvVersionId) {
        repository.closeCvSource(owner, cvVersionId);
    }

    /** Called by CV cleanup inside its owner transaction; confirmed rows are never removed. */
    public void deleteUnconfirmed(UUID owner, UUID cvVersionId) {
        repository.deleteUnconfirmed(owner, cvVersionId);
    }

    public record ConfirmedPresence(long revision, boolean present) {}

    public ConfirmedPresence confirmedPresence() {
        UUID owner = currentUser.userId();
        return gate.inOwnerTransaction(() -> new ConfirmedPresence(
                repository.confirmedRevision(owner), repository.hasConfirmed(owner)));
    }

    public ConfirmedSnapshot confirmedSnapshot() {
        UUID owner = currentUser.userId();
        return gate.inOwnerTransaction(() -> new ConfirmedSnapshot(
                repository.confirmedRevision(owner), repository.confirmedClaims(owner)));
    }

    public EvidenceDtos.Item patch(UUID id, EvidenceDtos.PatchRequest request) {
        UUID owner = currentUser.userId();
        return gate.inOwnerTransaction(() -> {
            var current = repository.findVisible(owner, id).orElseThrow(ResourceNotFoundException::new);
            if (!"confirmed".equals(current.status())) {
                throw new ConflictException("EVIDENCE_STATE_CONFLICT");
            }
            var merged = request.applyTo(new EvidenceDtos.CreateRequest(
                    current.kind(), current.title(), current.description(),
                    current.organization(), current.startDate(), current.endDate()));
            EvidenceValidation.validateCreate(merged);
            var updated = repository.updateConfirmed(owner, id, merged);
            boolean fitChanged = !Objects.equals(current.kind(), merged.kind())
                    || !Objects.equals(current.title(), merged.title())
                    || !Objects.equals(current.description(), merged.description());
            if (fitChanged) repository.bumpConfirmedRevision(owner);
            return updated;
        });
    }

    public void review(UUID id, EvidenceDtos.ReviewRequest request) {
        UUID owner = currentUser.userId();
        gate.inOwnerTransaction(() -> {
            var current = repository.findVisible(owner, id).orElseThrow(ResourceNotFoundException::new);
            if ("withdraw".equals(request.decision())) {
                if (!"confirmed".equals(current.status())) {
                    throw new ConflictException("EVIDENCE_STATE_CONFLICT");
                }
                repository.withdraw(owner, id);
                repository.bumpConfirmedRevision(owner);
                return null;
            }
            if ("reject".equals(request.decision())) {
                if (!"suggested".equals(current.status())) {
                    throw new ConflictException("EVIDENCE_STATE_CONFLICT");
                }
                repository.reject(owner, id);
                return null;
            }
            if (!"confirm".equals(request.decision())) {
                throw new ValidationFailure(List.of(new FieldError("decision", "INVALID")));
            }
            if (!"suggested".equals(current.status())) {
                throw new ConflictException("EVIDENCE_STATE_CONFLICT");
            }
            var base = new EvidenceDtos.CreateRequest(current.kind(), current.title(), current.description(),
                    current.organization(), current.startDate(), current.endDate());
            var merged = request.edits() == null ? base : request.edits().applyTo(base);
            EvidenceValidation.validateCreate(merged);
            repository.confirm(owner, id, merged);
            repository.bumpConfirmedRevision(owner);
            return null;
        });
    }

    public void deleteAllForOwner(UUID owner) {
        if (!currentUser.userId().equals(owner)) throw new ResourceNotFoundException();
        repository.deleteAll(owner);
    }

    public EvidenceDtos.Item find(UUID id) {
        return gate.inOwnerTransaction(
                () -> repository.findVisible(currentUser.userId(), id).orElseThrow(ResourceNotFoundException::new));
    }
}
