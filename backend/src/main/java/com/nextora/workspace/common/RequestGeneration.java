package com.nextora.workspace.common;

/** The generation captured before a request is parsed; checked again by every owner-guarded admission. */
public final class RequestGeneration {
    private RequestGeneration() {}

    public record Stamp(long generation, boolean pending) {}

    private static final ThreadLocal<Stamp> CURRENT = new ThreadLocal<>();

    public static Stamp current() {
        return CURRENT.get();
    }

    public static void set(Stamp stamp) {
        CURRENT.set(stamp);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
