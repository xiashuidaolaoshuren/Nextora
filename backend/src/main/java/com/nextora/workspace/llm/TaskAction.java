package com.nextora.workspace.llm;

import java.util.UUID;

public record TaskAction(UUID targetId, UUID actionId, String confirmationToken, String sessionId) {
    @Override public String toString() { return "TaskAction[redacted]"; }
}
