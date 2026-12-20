package com.nextora.workspace.matching;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.nextora.workspace.matching.MatchDtos.FitMappingView;

@Repository
class EvidenceFitRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    EvidenceFitRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record Attempt(
            UUID jobId,
            long sequence,
            UUID actionId,
            long jobRequirementsRevision,
            long confirmedEvidenceRevision,
            Instant admittedAt,
            Instant publishedAt,
            UUID modelCallId,
            boolean usable,
            String mappingsJson) {}

    long nextSequence(UUID owner, UUID jobId) {
        return jdbc.sql("""
                        SELECT COALESCE(MAX(refresh_sequence), 0) + 1
                        FROM evidence_fit_attempt WHERE user_id=:owner AND job_id=:job
                        """)
                .param("owner", owner).param("job", jobId)
                .query(Long.class).single();
    }

    void insertAdmitted(UUID owner, UUID jobId, long sequence, UUID actionId,
                        long jobRequirementsRevision, long confirmedEvidenceRevision,
                        Instant admittedAt, String inputHash) {
        jdbc.sql("""
                        INSERT INTO evidence_fit_attempt
                            (user_id, job_id, refresh_sequence, action_id, job_requirements_revision,
                             confirmed_evidence_revision, admitted_at, input_hash)
                        VALUES (:owner, :job, :sequence, :action, :jobRev, :evidenceRev, :admittedAt, :hash)
                        """)
                .param("owner", owner).param("job", jobId).param("sequence", sequence)
                .param("action", actionId).param("jobRev", jobRequirementsRevision)
                .param("evidenceRev", confirmedEvidenceRevision)
                .param("admittedAt", timestamp(admittedAt)).param("hash", inputHash)
                .update();
    }

    boolean publish(UUID owner, UUID jobId, long sequence, UUID actionId, String mappingsJson,
                    boolean usable, UUID modelCallId, Instant publishedAt) {
        int updated = jdbc.sql("""
                        UPDATE evidence_fit_attempt
                        SET published_at=:publishedAt, model_call_id=:callId, usable=:usable,
                            mappings=CAST(:mappings AS jsonb)
                        WHERE user_id=:owner AND job_id=:job AND refresh_sequence=:sequence
                            AND action_id=:action AND published_at IS NULL
                        """)
                .param("publishedAt", timestamp(publishedAt)).param("callId", modelCallId)
                .param("usable", usable).param("mappings", mappingsJson)
                .param("owner", owner).param("job", jobId).param("sequence", sequence)
                .param("action", actionId)
                .update();
        if (updated == 0) return false;
        jdbc.sql("""
                        UPDATE evidence_fit_attempt SET mappings = NULL
                        WHERE user_id=:owner AND job_id=:job AND mappings IS NOT NULL
                            AND refresh_sequence <> :sequence
                            AND refresh_sequence <> COALESCE((
                                SELECT MAX(refresh_sequence) FROM evidence_fit_attempt
                                WHERE user_id=:owner AND job_id=:job
                                    AND published_at IS NOT NULL AND usable
                            ), 0)
                        """)
                .param("owner", owner).param("job", jobId).param("sequence", sequence)
                .update();
        return true;
    }

    boolean isLatestAction(UUID owner, UUID jobId, long sequence, UUID actionId) {
        return jdbc.sql("""
                        SELECT EXISTS(
                            SELECT 1 FROM evidence_fit_attempt a
                            WHERE a.user_id=:owner AND a.job_id=:job AND a.refresh_sequence=:sequence
                                AND a.action_id=:action
                                AND a.refresh_sequence = (
                                    SELECT MAX(b.refresh_sequence) FROM evidence_fit_attempt b
                                    WHERE b.user_id=:owner AND b.job_id=:job
                                )
                        )
                        """)
                .param("owner", owner).param("job", jobId).param("sequence", sequence).param("action", actionId)
                .query(Boolean.class).single();
    }

    Optional<Attempt> findAttemptByAction(UUID owner, UUID jobId, UUID actionId) {
        return jdbc.sql("""
                        SELECT job_id, refresh_sequence, action_id, job_requirements_revision,
                               confirmed_evidence_revision, admitted_at, published_at, model_call_id,
                               usable, mappings::text AS mappings
                        FROM evidence_fit_attempt
                        WHERE user_id=:owner AND job_id=:job AND action_id=:action
                        """)
                .param("owner", owner).param("job", jobId).param("action", actionId)
                .query(this::mapAttempt).optional();
    }

    List<Attempt> listAttempts(UUID owner, UUID jobId) {
        return jdbc.sql("""
                        SELECT job_id, refresh_sequence, action_id, job_requirements_revision,
                               confirmed_evidence_revision, admitted_at, published_at, model_call_id,
                               usable, mappings::text AS mappings
                        FROM evidence_fit_attempt
                        WHERE user_id=:owner AND job_id=:job
                        ORDER BY refresh_sequence
                        """)
                .param("owner", owner).param("job", jobId).query(this::mapAttempt).list();
    }

    List<Attempt> listAllAttempts(UUID owner) {
        return jdbc.sql("""
                        SELECT job_id, refresh_sequence, action_id, job_requirements_revision,
                               confirmed_evidence_revision, admitted_at, published_at, model_call_id,
                               usable, mappings::text AS mappings
                        FROM evidence_fit_attempt
                        WHERE user_id=:owner
                        ORDER BY job_id, refresh_sequence
                        """)
                .param("owner", owner).query(this::mapAttempt).list();
    }

    List<FitMappingView> readMappings(String mappingsJson) {
        if (mappingsJson == null) return List.of();
        return json.readValue(mappingsJson, new TypeReference<List<FitMappingView>>() {});
    }

    private Attempt mapAttempt(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        OffsetDateTime published = rs.getObject("published_at", OffsetDateTime.class);
        return new Attempt(
                rs.getObject("job_id", UUID.class),
                rs.getLong("refresh_sequence"),
                rs.getObject("action_id", UUID.class),
                rs.getLong("job_requirements_revision"),
                rs.getLong("confirmed_evidence_revision"),
                rs.getObject("admitted_at", OffsetDateTime.class).toInstant(),
                published == null ? null : published.toInstant(),
                rs.getObject("model_call_id", UUID.class),
                rs.getBoolean("usable"),
                rs.getString("mappings"));
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
