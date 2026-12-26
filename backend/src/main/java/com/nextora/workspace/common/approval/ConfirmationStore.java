package com.nextora.workspace.common.approval;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Short-lived, single-use approval grants. Only a digest is kept; the token itself is returned once.
 */
@Component
public class ConfirmationStore {

    private static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final int MAX_GRANTS_PER_OWNER = 64;

    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Grant> byDigest = new ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public ConfirmationStore(Clock clock) {
        this.clock = clock;
    }

    public record Grant(
            String digest,
            UUID userId,
            String sessionId,
            String purpose,
            UUID resourceId,
            UUID actionId,
            Long expectedRevision,
            String intentFingerprint,
            Instant expiresAt) {}

    public String issue(
            UUID userId,
            String sessionId,
            String purpose,
            UUID resourceId,
            UUID actionId,
            Long expectedRevision,
            String intentFingerprint) {
        prune();
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        String digest = digest(token);
        Grant grant =
                new Grant(
                        digest,
                        userId,
                        sessionId,
                        purpose,
                        resourceId,
                        actionId,
                        expectedRevision,
                        intentFingerprint,
                        clock.instant().plus(LIFETIME));
        byDigest.put(digest, grant);
        return token;
    }

    public Optional<Grant> peek(
            String token, UUID userId, String sessionId, String purpose, UUID resourceId, UUID actionId) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Grant grant = byDigest.get(digest(token));
        if (grant == null
                || grant.expiresAt().isBefore(clock.instant())
                || !grant.userId().equals(userId)
                || !grant.sessionId().equals(sessionId)
                || !grant.purpose().equals(purpose)
                || !grant.resourceId().equals(resourceId)
                || !grant.actionId().equals(actionId)) {
            return Optional.empty();
        }
        return Optional.of(grant);
    }

    public boolean consume(String token) {
        return token != null && byDigest.remove(digest(token)) != null;
    }

    public void revokeAll(UUID userId) {
        byDigest.values().removeIf(grant -> grant.userId().equals(userId));
    }

    private void prune() {
        Instant now = clock.instant();
        byDigest.values().removeIf(grant -> grant.expiresAt().isBefore(now));
        if (byDigest.size() > MAX_GRANTS_PER_OWNER) {
            List<String> stale = byDigest.values().stream()
                    .sorted((a, b) -> a.expiresAt().compareTo(b.expiresAt()))
                    .limit(byDigest.size() - MAX_GRANTS_PER_OWNER)
                    .map(Grant::digest)
                    .toList();
            stale.forEach(byDigest::remove);
        }
    }

    static String digest(String token) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
