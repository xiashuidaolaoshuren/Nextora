package com.nextora.workspace.llm;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** A caller-owned input snapshot. Use an immutable revision value with meaningful equality.
 *  The local guard runs inside the owner transaction before dispatch and before publication.
 *  It must check the source used to construct this snapshot and must not do network or file I/O.
 */
public record TaskAdmission<T>(T input, Object revision, BooleanSupplier stillCurrent) {
    public TaskAdmission {
        Objects.requireNonNull(input);
        Objects.requireNonNull(revision);
        Objects.requireNonNull(stillCurrent);
    }
}
