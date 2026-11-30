package com.nextora.workspace.tracker;

import com.nextora.workspace.common.api.JsonOptional;

public record PatchApplicationRequest(
        JsonOptional<String> deadline, JsonOptional<String> notes, JsonOptional<java.util.UUID> submittedCvVersionId) {

    public PatchApplicationRequest {
        if (deadline == null) deadline = JsonOptional.absent();
        if (notes == null) notes = JsonOptional.absent();
        if (submittedCvVersionId == null) submittedCvVersionId = JsonOptional.absent();
    }
}
