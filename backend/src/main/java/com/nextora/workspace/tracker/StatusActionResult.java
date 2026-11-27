package com.nextora.workspace.tracker;

import java.util.UUID;

public record StatusActionResult(
        UUID actionId, UUID eventId, boolean replayed, String currentStatus, long statusRevision) {}
