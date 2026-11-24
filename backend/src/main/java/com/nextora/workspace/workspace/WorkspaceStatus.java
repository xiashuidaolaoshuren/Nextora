package com.nextora.workspace.workspace;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkspaceStatus(String storage, ModelStatus model, int disclosureVersion) {}
