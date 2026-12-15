package com.nextora.workspace.workspace;

import com.nextora.workspace.common.approval.ProviderDisclosure;
import com.nextora.workspace.llm.LlmGateway;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class WorkspaceController {

    private final LlmGateway modelAvailability;

    public WorkspaceController(LlmGateway modelAvailability) {
        this.modelAvailability = modelAvailability;
    }

    @GetMapping("/workspace")
    public WorkspaceStatus workspace() {
        return new WorkspaceStatus("local", modelAvailability.availability(), ProviderDisclosure.VERSION);
    }
}
