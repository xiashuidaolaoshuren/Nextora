package com.nextora.workspace.common.approval;

import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Verifies an approval grant. Action services receive only this capability, never the issuer.
 * Verification never consumes a grant; consumption is the caller's last step in a successful
 * mutation so a failed write leaves the approval usable.
 */
@Component
public class ConfirmationVerifier {

    private final ConfirmationStore store;

    public ConfirmationVerifier(ConfirmationStore store) {
        this.store = store;
    }

    public boolean verify(
            String token,
            String sessionId,
            UUID userId,
            String purpose,
            UUID resourceId,
            UUID actionId,
            String intentFingerprint) {
        Optional<ConfirmationStore.Grant> grant =
                store.peek(token, userId, sessionId, purpose, resourceId, actionId);
        return grant.isPresent() && grant.get().intentFingerprint().equals(intentFingerprint);
    }

    public void consume(String token) {
        store.consume(token);
    }

    public void revokeAll(UUID userId) {
        store.revokeAll(userId);
    }
}
