package com.nextora.workspace.common.approval;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Versioned canonical encoding of an approved intent; never includes the token or transport data. */
public final class IntentFingerprint {

    private IntentFingerprint() {}

    public static String applied(UUID applicationId, UUID actionId, long expectedRevision, String note) {
        return sha256(
                "v1|application_applied|"
                        + applicationId
                        + "|"
                        + actionId
                        + "|"
                        + expectedRevision
                        + "|applied|"
                        + (note == null ? "" : note));
    }

    public static String jobRemove(UUID jobId, UUID actionId) {
        return sha256("v1|job_remove|" + jobId + "|" + actionId);
    }

    public static String cvDelete(UUID cvId, UUID actionId) {
        return sha256("v1|cv_delete|" + cvId + "|" + actionId);
    }

    public static String workspaceDelete(UUID owner, UUID actionId, long generation) {
        return sha256("v1|workspace_delete_all|" + owner + "|" + actionId + "|" + generation);
    }

    public static String providerTask(
            String purpose,
            UUID resourceId,
            UUID actionId,
            long epoch,
            String provider,
            String model,
            int disclosureVersion,
            List<String> categories) {
        return sha256(
                "v1|provider_task|"
                        + purpose
                        + "|"
                        + resourceId
                        + "|"
                        + actionId
                        + "|"
                        + epoch
                        + "|"
                        + provider
                        + "|"
                        + model
                        + "|"
                        + disclosureVersion
                        + "|"
                        + String.join(",", categories));
    }

    private static String sha256(String canonical) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
