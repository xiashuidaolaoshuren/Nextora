package com.nextora.workspace.workspace;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelStatus(boolean available, String provider, String model) {

    public static ModelStatus unavailable() {
        return new ModelStatus(false, null, null);
    }
}
