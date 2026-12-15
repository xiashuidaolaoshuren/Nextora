package com.nextora.workspace.evidence;

import com.nextora.workspace.llm.FitSource;

import java.util.List;

/** A consistent view for Evidence Fit and other consumers of Confirmed Evidence. */
public record ConfirmedSnapshot(long revision, List<FitSource.Claim> items) {
    public ConfirmedSnapshot {
        items = List.copyOf(items);
    }
}
