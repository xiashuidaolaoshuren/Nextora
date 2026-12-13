package com.nextora.workspace.llm;

import java.util.List;

/** Unverified extraction. The Job module owns quote verification and merge. */
public record ExtractionDraft(
        Quoted<String> title, Quoted<String> hiringCompany, Quoted<String> posterName,
        Quoted<String> posterType, Quoted<String> district, Quoted<String> workMode,
        Quoted<Integer> salaryMinHkdMonthly, Quoted<Integer> salaryMaxHkdMonthly, Quoted<String> deadline,
        Quoted<String> employmentType, Quoted<String> experienceLevel,
        List<Condition> conditions, List<Requirement> requirements) {
    public record Quoted<T>(T value, String quote) {
        @Override public String toString() { return "Quoted[redacted]"; }
    }
    public record Condition(String kind, String text, String quote) {
        @Override public String toString() { return "Condition[redacted]"; }
    }
    public record Requirement(String priority, String text, String quote) {
        @Override public String toString() { return "Requirement[redacted]"; }
    }
}
