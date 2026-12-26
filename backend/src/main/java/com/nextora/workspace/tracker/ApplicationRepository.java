package com.nextora.workspace.tracker;

import com.nextora.workspace.job.JobDtos.JobSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.nextora.workspace.tracker.ApplicationDtos.ApplicationEventView;
import static com.nextora.workspace.tracker.ApplicationDtos.ApplicationView;

@Repository
public class ApplicationRepository {

    private final JdbcClient jdbc;

    public ApplicationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, UUID id, UUID jobId, String deadline, String notes, UUID submittedCvVersionId) {
        jdbc.sql(
                        """
                                INSERT INTO application
                                    (user_id, id, job_id, status, status_revision, deadline, notes, submitted_cv_version_id)
                                VALUES (:u, :id, :job, 'saved', 0, :deadline, :notes, :cv)
                                """)
                .param("u", userId)
                .param("id", id)
                .param("job", jobId)
                .param("deadline", parseDate(deadline))
                .param("notes", notes)
                .param("cv", submittedCvVersionId)
                .update();
    }

    public Optional<UUID> findJobId(UUID userId, UUID id) {
        return jdbc.sql("SELECT job_id FROM application WHERE user_id = :u AND id = :id")
                .param("u", userId)
                .param("id", id)
                .query(UUID.class)
                .optional();
    }

    public Optional<ApplicationView> find(UUID userId, UUID id, JobSummary job) {
        return jdbc.sql(
                        """
                                SELECT job_id, status, status_revision, deadline, notes, applied_at,
                                       submitted_cv_version_id, created_at, updated_at
                                FROM application WHERE user_id = :u AND id = :id
                                """)
                .param("u", userId)
                .param("id", id)
                .query(
                        (rs, rowNum) ->
                                new ApplicationView(
                                        id,
                                        (UUID) rs.getObject("job_id"),
                                        job,
                                        rs.getString("status"),
                                        rs.getLong("status_revision"),
                                        dateToString(rs.getDate("deadline")),
                                        rs.getString("notes"),
                                        rs.getTimestamp("applied_at") == null
                                                ? null
                                                : rs.getTimestamp("applied_at").toInstant(),
                                        (UUID) rs.getObject("submitted_cv_version_id"),
                                        rs.getTimestamp("created_at").toInstant(),
                                        rs.getTimestamp("updated_at").toInstant()))
                .optional();
    }

    public List<UUID> listIds(UUID userId, String status, boolean descending) {
        String filter = status == null ? "" : " AND status = :status";
        String order =
                descending
                        ? " ORDER BY deadline DESC NULLS LAST, id DESC"
                        : " ORDER BY deadline ASC NULLS LAST, id ASC";
        var stmt = jdbc.sql("SELECT id FROM application WHERE user_id = :u" + filter + order).param("u", userId);
        if (status != null) {
            stmt = stmt.param("status", status);
        }
        return stmt.query(UUID.class).list();
    }

    public void updateMetadata(UUID userId, UUID id, String deadline, String notes, UUID submittedCvVersionId) {
        jdbc.sql(
                        """
                                UPDATE application SET deadline = :deadline, notes = :notes,
                                    submitted_cv_version_id = :cv, updated_at = NOW()
                                WHERE user_id = :u AND id = :id
                                """)
                .param("u", userId)
                .param("id", id)
                .param("deadline", parseDate(deadline))
                .param("notes", notes)
                .param("cv", submittedCvVersionId)
                .update();
    }

    public record ApplicationState(String status, long statusRevision) {}

    public Optional<ApplicationState> state(UUID userId, UUID id) {
        return jdbc.sql("SELECT status, status_revision FROM application WHERE user_id = :u AND id = :id")
                .param("u", userId)
                .param("id", id)
                .query((rs, rowNum) -> new ApplicationState(rs.getString("status"), rs.getLong("status_revision")))
                .optional();
    }

    public void insertEvent(
            UUID userId,
            UUID applicationId,
            UUID eventId,
            UUID actionId,
            String fromStatus,
            String toStatus,
            java.time.Instant occurredAt,
            String note,
            long statusRevision) {
        jdbc.sql(
                        """
                                INSERT INTO application_status_event
                                (user_id, application_id, id, action_id, from_status, to_status, occurred_at, note, status_revision)
                                VALUES (:u, :app, :id, :action, :from, :to, :at, :note, :rev)
                                """)
                .param("u", userId)
                .param("app", applicationId)
                .param("id", eventId)
                .param("action", actionId)
                .param("from", fromStatus)
                .param("to", toStatus)
                .param("at", java.sql.Timestamp.from(occurredAt))
                .param("note", note)
                .param("rev", statusRevision)
                .update();
    }

    public void updateStatus(
            UUID userId,
            UUID id,
            String status,
            long statusRevision,
            java.time.Instant now,
            java.time.Instant appliedAt) {
        jdbc.sql(
                        """
                                UPDATE application
                                SET status = :status, status_revision = :rev, updated_at = :now,
                                    applied_at = COALESCE(:appliedAt, applied_at)
                                WHERE user_id = :u AND id = :id
                                """)
                .param("status", status)
                .param("rev", statusRevision)
                .param("now", java.sql.Timestamp.from(now))
                .param("appliedAt", appliedAt == null ? null : java.sql.Timestamp.from(appliedAt))
                .param("u", userId)
                .param("id", id)
                .update();
    }

    public record Receipt(UUID eventId, String intentHash) {}

    public Optional<Receipt> findReceipt(UUID userId, UUID applicationId, UUID actionId) {
        return jdbc.sql(
                        """
                                SELECT event_id, intent_hash FROM application_action_receipt
                                WHERE user_id = :u AND application_id = :app AND action_id = :action
                                """)
                .param("u", userId)
                .param("app", applicationId)
                .param("action", actionId)
                .query(
                        (rs, rowNum) ->
                                new Receipt((UUID) rs.getObject("event_id"), rs.getString("intent_hash")))
                .optional();
    }

    public void insertReceipt(
            UUID userId, UUID applicationId, UUID actionId, String intentHash, UUID eventId) {
        jdbc.sql(
                        """
                                INSERT INTO application_action_receipt
                                (user_id, application_id, action_id, intent_hash, event_id)
                                VALUES (:u, :app, :action, :hash, :event)
                                """)
                .param("u", userId)
                .param("app", applicationId)
                .param("action", actionId)
                .param("hash", intentHash)
                .param("event", eventId)
                .update();
    }

    public boolean exists(UUID userId, UUID id) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM application WHERE user_id = :u AND id = :id")
                .param("u", userId)
                .param("id", id)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    public List<ApplicationEventView> events(UUID userId, UUID applicationId) {
        return jdbc.sql(
                        """
                                SELECT id, action_id, from_status, to_status, occurred_at, note, status_revision
                                FROM application_status_event
                                WHERE user_id = :u AND application_id = :id
                                ORDER BY status_revision ASC
                                """)
                .param("u", userId)
                .param("id", applicationId)
                .query(
                        (rs, rowNum) ->
                                new ApplicationEventView(
                                        (UUID) rs.getObject("id"),
                                        applicationId,
                                        (UUID) rs.getObject("action_id"),
                                        rs.getString("from_status"),
                                        rs.getString("to_status"),
                                        rs.getTimestamp("occurred_at").toInstant(),
                                        rs.getString("note"),
                                        rs.getLong("status_revision")))
                .list();
    }

    void deleteAll(UUID owner) {
        jdbc.sql("DELETE FROM application WHERE user_id = :owner").param("owner", owner).update();
    }

    private static Date parseDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        return Date.valueOf(iso);
    }

    private static String dateToString(Date date) {
        return date == null ? null : date.toLocalDate().toString();
    }
}
