package com.nextora.workspace.llm;

import java.util.UUID;

public record TaskResult(UUID callId, String disposition, boolean replayed) {}
