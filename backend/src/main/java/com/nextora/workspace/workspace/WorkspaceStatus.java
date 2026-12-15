package com.nextora.workspace.workspace;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nextora.workspace.llm.ModelStatus;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkspaceStatus(String storage, ModelStatus model, int disclosureVersion) {}
