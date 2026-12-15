package com.nextora.workspace.evidence;

import java.util.UUID;

/** The public result of one explicitly authorized suggestion action. */
public record EvidenceSuggestionResult(UUID callId, String disposition, boolean replayed) {}
