package com.nextora.workspace.workspace;

import org.springframework.stereotype.Component;

@Component
public class UnavailableModelAvailability {

    public ModelStatus modelStatus() {
        return ModelStatus.unavailable();
    }
}
