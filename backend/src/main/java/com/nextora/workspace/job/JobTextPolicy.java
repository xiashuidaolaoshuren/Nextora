package com.nextora.workspace.job;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class JobTextPolicy {

    private static final Set<Integer> ZERO_WIDTH = Set.of(0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF);

    private static final List<Pattern> INSTRUCTION_PATTERNS = List.of(
            // Escaped: in a Java string literal "\s" is a plain space, which would miss line breaks.
            Pattern.compile(
                    "\\b(?:ignore|disregard)\\s+(?:(?:all|any|the|of)\\s+)*(?:previous|prior|above|earlier|preceding)\\s+instructions\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE),
            Pattern.compile("忽略之前的指示"),
            Pattern.compile("忽略先前指示")
    );

    private JobTextPolicy() {}

    public static String duplicateKey(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        String normalized = stripControlsAndZeroWidthForKey(rawText);
        String collapsed = normalized.replaceAll("\\s+", " ").trim();
        return collapsed.isEmpty() ? null : collapsed;
    }

    public static SanitizeResult sanitize(String rawText) {
        if (rawText == null) {
            return new SanitizeResult(null, List.of());
        }
        StringBuilder cleaned = new StringBuilder();
        List<Integer> cleanedToOriginal = new ArrayList<>();
        List<SanitizationNotice> notices = new ArrayList<>();

        int runStart = -1;
        String runReason = null;

        for (int i = 0; i < rawText.length(); ) {
            char c = rawText.charAt(i);
            int cp = rawText.codePointAt(i);
            int charLen = Character.charCount(cp);
            RemovalKind kind = removalKind(cp, c);
            if (kind != null) {
                String reason = kind.reason();
                if (runReason == null || !runReason.equals(reason)) {
                    flushRun(rawText, notices, runStart, i, runReason);
                    runStart = i;
                    runReason = reason;
                }
            } else {
                flushRun(rawText, notices, runStart, i, runReason);
                runStart = -1;
                runReason = null;
                for (int j = 0; j < charLen; j++) {
                    cleaned.append(rawText.charAt(i + j));
                    cleanedToOriginal.add(i + j);
                }
            }
            i += charLen;
        }
        flushRun(rawText, notices, runStart, rawText.length(), runReason);

        String cleanedStr = cleaned.toString();
        StringBuilder outbound = new StringBuilder();
        List<SanitizationNotice> allNotices = new ArrayList<>(notices);

        int pos = 0;
        while (pos < cleanedStr.length()) {
            MatchSpan instruction = findInstructionAt(cleanedStr, pos);
            if (instruction == null) {
                outbound.append(cleanedStr.charAt(pos));
                pos++;
                continue;
            }
            int origStart = cleanedToOriginal.get(instruction.start());
            int origEnd = originalEndExclusive(rawText, cleanedToOriginal, instruction.end());
            appendInstructionNotice(allNotices, origStart, origEnd);
            pos = instruction.end();
        }

        return new SanitizeResult(outbound.toString(), coalesceNotices(allNotices));
    }

    private static void appendInstructionNotice(List<SanitizationNotice> notices, int start, int end) {
        if (start >= end) {
            return;
        }
        notices.add(new SanitizationNotice(start, end, "apparent_model_instruction"));
    }

    private static int originalEndExclusive(String raw, List<Integer> cleanedToOriginal, int cleanedEnd) {
        if (cleanedEnd <= 0) {
            return 0;
        }
        int lastOrig = cleanedToOriginal.get(cleanedEnd - 1);
        int end = lastOrig + 1;
        if (end < raw.length() && Character.isLowSurrogate(raw.charAt(end))) {
            end++;
        }
        return end;
    }

    private static MatchSpan findInstructionAt(String cleaned, int from) {
        String tail = cleaned.substring(from);
        for (Pattern pattern : INSTRUCTION_PATTERNS) {
            Matcher m = pattern.matcher(tail);
            if (m.lookingAt()) {
                return new MatchSpan(from, from + m.end());
            }
        }
        return null;
    }

    private static void flushRun(
            String raw, List<SanitizationNotice> notices, int runStart, int index, String runReason) {
        if (runStart < 0 || runReason == null) {
            return;
        }
        notices.add(new SanitizationNotice(runStart, index, runReason));
    }

    private static List<SanitizationNotice> coalesceNotices(List<SanitizationNotice> notices) {
        if (notices.isEmpty()) {
            return notices;
        }
        List<SanitizationNotice> out = new ArrayList<>();
        SanitizationNotice current = notices.get(0);
        for (int i = 1; i < notices.size(); i++) {
            SanitizationNotice next = notices.get(i);
            if (current.end() == next.start() && current.reason().equals(next.reason())) {
                current = new SanitizationNotice(current.start(), next.end(), current.reason());
            } else {
                out.add(current);
                current = next;
            }
        }
        out.add(current);
        return out;
    }

    private static RemovalKind removalKind(int cp, char c) {
        if (ZERO_WIDTH.contains(cp)) {
            return RemovalKind.ZERO_WIDTH;
        }
        if (c == '\n') {
            return null;
        }
        if (Character.isISOControl(cp)) {
            return RemovalKind.CONTROL;
        }
        return null;
    }

    private static String stripControlsAndZeroWidthForKey(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            int len = Character.charCount(cp);
            if (!ZERO_WIDTH.contains(cp) && !isControlRemovedForKey(cp)) {
                sb.appendCodePoint(cp);
            }
            i += len;
        }
        return sb.toString();
    }

    private static boolean isControlRemovedForKey(int cp) {
        return Character.isISOControl(cp) && cp != '\n';
    }

    private enum RemovalKind {
        ZERO_WIDTH("zero_width_character"),
        CONTROL("control_character");

        private final String reason;

        RemovalKind(String reason) {
            this.reason = reason;
        }

        String reason() {
            return reason;
        }
    }

    private record MatchSpan(int start, int end) {}

    public record SanitizeResult(String sanitizedText, List<SanitizationNotice> notices) {}

    public record SanitizationNotice(int start, int end, String reason) {}
}
