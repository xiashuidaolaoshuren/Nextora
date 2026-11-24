package com.nextora.workspace.workspace;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class WorkspaceController {

    private final UnavailableModelAvailability modelAvailability;

    public WorkspaceController(UnavailableModelAvailability modelAvailability) {
        this.modelAvailability = modelAvailability;
    }

    @GetMapping("/workspace")
    public WorkspaceStatus workspace() {
        return new WorkspaceStatus("local", modelAvailability.modelStatus(), 1);
    }
}
