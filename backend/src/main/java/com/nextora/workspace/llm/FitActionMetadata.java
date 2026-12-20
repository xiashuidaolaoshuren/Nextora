package com.nextora.workspace.llm;

import java.util.UUID;

public record FitActionMetadata(UUID actionId, UUID targetId, String disposition, UUID latestCallId) {}
