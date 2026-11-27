package com.nextora.workspace.tracker;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import com.nextora.workspace.common.api.ConflictException;
import com.nextora.workspace.common.approval.ConfirmationVerifier;
import com.nextora.workspace.common.approval.IntentFingerprint;
import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ResourceNotFoundException;
import com.nextora.workspace.common.api.ValidationFailure;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class StatusActionService {

    private static final Set<String> STATUSES =
            Set.of("saved", "preparing", "applied", "interviewing", "offer", "rejected", "withdrawn");

    private final CurrentUser currentUser;
    private final OwnerWorkGate ownerWorkGate;
    private final ApplicationRepository repository;
    private final ConfirmationVerifier confirmations;
    private final Clock clock;

    public StatusActionService(
            CurrentUser currentUser,
            OwnerWorkGate ownerWorkGate,
            ApplicationRepository repository,
            ConfirmationVerifier confirmations,
            Clock clock) {
        this.currentUser = currentUser;
        this.ownerWorkGate = ownerWorkGate;
        this.repository = repository;
        this.confirmations = confirmations;
        this.clock = clock;
    }

    public StatusActionResult apply(UUID applicationId, StatusAction action, String sessionId) {
        validate(action);
        UUID userId = currentUser.userId();
        String intentHash = fingerprint(applicationId, action);
        return ownerWorkGate.inOwnerTransaction(() -> {
            ApplicationRepository.ApplicationState state =
                    repository.state(userId, applicationId).orElseThrow(ResourceNotFoundException::new);

            Optional<ApplicationRepository.Receipt> receipt =
                    repository.findReceipt(userId, applicationId, action.actionId());
            if (receipt.isPresent()) {
                ApplicationRepository.Receipt found = receipt.get();
                if (!found.intentHash().equals(intentHash)) {
                    throw new ConflictException("ACTION_ID_CONFLICT");
                }
                return new StatusActionResult(
                        action.actionId(),
                        found.eventId(),
                        true,
                        state.status(),
                        state.statusRevision());
            }

            if (action.expectedStatusRevision() != state.statusRevision()) {
                throw new ConflictException("STATUS_STALE", state.status(), state.statusRevision());
            }
            if (action.toStatus().equals(state.status())) {
                repository.insertReceipt(userId, applicationId, action.actionId(), intentHash, null);
                return new StatusActionResult(
                        action.actionId(), null, false, state.status(), state.statusRevision());
            }
            String token = action.confirmationToken();
            boolean enteringApplied = "applied".equals(action.toStatus());
            if (enteringApplied) {
                boolean approved =
                        confirmations.verify(
                                token,
                                sessionId,
                                userId,
                                "application_applied",
                                applicationId,
                                action.actionId(),
                                IntentFingerprint.applied(
                                        applicationId,
                                        action.actionId(),
                                        action.expectedStatusRevision(),
                                        action.note()));
                if (!approved) {
                    throw new ConflictException("CONFIRMATION_REQUIRED");
                }
            }
            long nextRevision = state.statusRevision() + 1;
            UUID eventId = UUID.randomUUID();
            repository.insertEvent(
                    userId,
                    applicationId,
                    eventId,
                    action.actionId(),
                    state.status(),
                    action.toStatus(),
                    clock.instant(),
                    action.note(),
                    nextRevision);
            repository.updateStatus(
                    userId,
                    applicationId,
                    action.toStatus(),
                    nextRevision,
                    clock.instant(),
                    enteringApplied ? clock.instant() : null);
            repository.insertReceipt(userId, applicationId, action.actionId(), intentHash, eventId);
            if (enteringApplied) {
                confirmations.consume(token);
            }
            return new StatusActionResult(
                    action.actionId(), eventId, false, action.toStatus(), nextRevision);
        });
    }

    private static String fingerprint(UUID applicationId, StatusAction action) {
        String canonical =
                "v1\n"
                        + applicationId
                        + "\n"
                        + action.actionId()
                        + "\n"
                        + action.expectedStatusRevision()
                        + "\n"
                        + action.toStatus()
                        + "\n"
                        + (action.note() == null ? "" : action.note());
        try {
            byte[] digest =
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void validate(StatusAction action) {
        List<FieldError> errors = new java.util.ArrayList<>();
        if (action.actionId() == null) {
            errors.add(new FieldError("actionId", "BLANK"));
        }
        if (action.toStatus() == null || !STATUSES.contains(action.toStatus())) {
            errors.add(new FieldError("toStatus", "UNSUPPORTED_VALUE"));
        }
        if (action.expectedStatusRevision() < 0) {
            errors.add(new FieldError("expectedStatusRevision", "UNSUPPORTED_VALUE"));
        }
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
    }
}
