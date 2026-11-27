package com.nextora.workspace.common.api;

/**
 * Tristate for PATCH: absent (unchanged), present null (clear), present value.
 */
public final class JsonOptional<T> {

    private final boolean defined;
    private final T value;

    private JsonOptional(boolean defined, T value) {
        this.defined = defined;
        this.value = value;
    }

    public static <T> JsonOptional<T> absent() {
        return new JsonOptional<>(false, null);
    }

    public static <T> JsonOptional<T> ofNull() {
        return new JsonOptional<>(true, null);
    }

    public static <T> JsonOptional<T> of(T value) {
        return new JsonOptional<>(true, value);
    }

    public boolean isDefined() {
        return defined;
    }

    public T value() {
        return value;
    }
}
