package com.nextora.workspace.evidence;

import com.nextora.workspace.common.api.JsonOptional;

import java.util.UUID;

public final class EvidenceDtos {
    private EvidenceDtos() {}

    public record Item(
            UUID id,
            String kind,
            String title,
            String description,
            String organization,
            String startDate,
            String endDate,
            String source,
            UUID cvVersionId,
            String status) {}

    public record CreateRequest(
            String kind,
            String title,
            String description,
            String organization,
            String startDate,
            String endDate) {}

    public record ReviewRequest(String decision, PatchRequest edits) {}

    public record PatchRequest(
            JsonOptional<String> kind,
            JsonOptional<String> title,
            JsonOptional<String> description,
            JsonOptional<String> organization,
            JsonOptional<String> startDate,
            JsonOptional<String> endDate) {
        CreateRequest applyTo(CreateRequest current) {
            return new CreateRequest(
                    kind.isDefined() ? kind.value() : current.kind(),
                    title.isDefined() ? title.value() : current.title(),
                    description.isDefined() ? description.value() : current.description(),
                    organization.isDefined() ? organization.value() : current.organization(),
                    startDate.isDefined() ? startDate.value() : current.startDate(),
                    endDate.isDefined() ? endDate.value() : current.endDate());
        }
    }
}
