package com.nextora.workspace.tracker;

import java.util.UUID;

public record StatusAction(
        UUID actionId, long expectedStatusRevision, String toStatus, String note, String confirmationToken) {}
