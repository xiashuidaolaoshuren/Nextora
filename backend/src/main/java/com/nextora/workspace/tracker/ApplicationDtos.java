package com.nextora.workspace.tracker;

import com.nextora.workspace.job.JobDtos.JobSummary;

import java.time.Instant;
import java.util.UUID;

public final class ApplicationDtos {

    private ApplicationDtos() {}

    public record CreateApplicationRequest(UUID jobId, String deadline, String notes, UUID submittedCvVersionId) {}

    public record ApplicationView(
            UUID id,
            UUID jobId,
            JobSummary job,
            String status,
            long statusRevision,
            String deadline,
            String notes,
            Instant appliedAt,
            UUID submittedCvVersionId,
            Instant createdAt,
            Instant updatedAt) {}

    public record ApplicationEventView(
            UUID id,
            UUID applicationId,
            UUID actionId,
            String fromStatus,
            String toStatus,
            Instant occurredAt,
            String note,
            long statusRevision) {}
}
