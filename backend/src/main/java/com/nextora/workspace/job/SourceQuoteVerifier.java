package com.nextora.workspace.job;

/** Verifies an exact, unnormalized quote against immutable original Job text. */
public final class SourceQuoteVerifier {
    private SourceQuoteVerifier() {}

    public record Span(int start, int end) {}
    public record Verification(String status, String quote, Span span) {
        public boolean verified() { return "verified".equals(status); }
    }

    public static Verification verify(String rawText, String quote) {
        if (quote == null || quote.isBlank()) return new Verification("none", null, null);
        if (rawText == null) return new Verification("unverified", quote, null);
        int start = rawText.indexOf(quote);
        if (start < 0) return new Verification("unverified", quote, null);
        return new Verification("verified", quote, new Span(start, start + quote.length()));
    }

    public static String status(String origin, String quote, String rawText) {
        if ("not_applicable".equals(origin)) return "not_applicable";
        return verify(rawText, quote).status();
    }
}
