package com.nextora.workspace.llm;

import java.util.List;

/** Unreviewed proposals. Their provenance and review status are assigned locally. */
public record SuggestionDraft(List<Item> items) {
    public record Item(String kind, String title, String description, String organization,
                       String startDate, String endDate) {
        @Override public String toString() { return "Item[redacted]"; }
    }
}
