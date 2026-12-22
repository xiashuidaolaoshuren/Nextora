package com.nextora.workspace.evidence;

import com.nextora.workspace.llm.FitSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class EvidenceRepository {

    private static final String COLUMNS = """
            id, kind, title, description, organization, start_date, end_date, source, cv_version_id, status
            """;

    private final JdbcClient jdbc;

    EvidenceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long confirmedRevision(UUID owner) {
        return jdbc.sql("SELECT confirmed_evidence_revision FROM workspace_state WHERE user_id=:owner")
                .param("owner", owner).query(Long.class).single();
    }

    boolean hasConfirmed(UUID owner) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM evidence_item WHERE user_id=:owner AND status='confirmed')
                """).param("owner", owner).query(Boolean.class).single();
    }

    void bumpConfirmedRevision(UUID owner) {
        jdbc.sql("""
                UPDATE workspace_state SET confirmed_evidence_revision = confirmed_evidence_revision + 1,
                    updated_at = NOW()
                WHERE user_id=:owner
                """).param("owner", owner).update();
    }

    EvidenceDtos.Item insert(UUID owner, UUID id, EvidenceDtos.CreateRequest request,
                             String source, UUID cvVersionId, String status) {
        return jdbc.sql("""
                INSERT INTO evidence_item (user_id, id, kind, title, description, organization,
                                           start_date, end_date, source, cv_version_id, status)
                VALUES (:owner, :id, :kind, :title, :description, :organization,
                        :startDate, :endDate, :source, :cv, :status)
                RETURNING %s
                """.formatted(COLUMNS))
                .param("owner", owner).param("id", id).param("kind", request.kind())
                .param("title", request.title()).param("description", request.description())
                .param("organization", request.organization()).param("startDate", request.startDate())
                .param("endDate", request.endDate()).param("source", source).param("cv", cvVersionId)
                .param("status", status)
                .query((rs, n) -> item(rs)).single();
    }

    List<EvidenceDtos.Item> listVisible(UUID owner) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM evidence_item WHERE user_id=:owner"
                        + " AND (source_closed IS FALSE OR status = 'confirmed')"
                        + " ORDER BY created_at DESC, id DESC")
                .param("owner", owner).query((rs, n) -> item(rs)).list();
    }

    List<FitSource.Claim> confirmedClaims(UUID owner) {
        return jdbc.sql("""
                SELECT id, kind, title, description FROM evidence_item
                WHERE user_id=:owner AND status='confirmed'
                ORDER BY id
                """).param("owner", owner)
                .query((rs, n) -> new FitSource.Claim(rs.getObject("id", UUID.class), rs.getString("kind"),
                        rs.getString("title"), rs.getString("description")))
                .list();
    }

    EvidenceDtos.Item updateConfirmed(UUID owner, UUID id, EvidenceDtos.CreateRequest request) {
        return jdbc.sql("""
                UPDATE evidence_item SET kind=:kind, title=:title, description=:description,
                    organization=:organization, start_date=:startDate, end_date=:endDate, updated_at=NOW()
                WHERE user_id=:owner AND id=:id AND status='confirmed'
                RETURNING %s
                """.formatted(COLUMNS))
                .param("owner", owner).param("id", id).param("kind", request.kind())
                .param("title", request.title()).param("description", request.description())
                .param("organization", request.organization()).param("startDate", request.startDate())
                .param("endDate", request.endDate())
                .query((rs, n) -> item(rs)).single();
    }

    EvidenceDtos.Item confirm(UUID owner, UUID id, EvidenceDtos.CreateRequest request) {
        return jdbc.sql("""
                UPDATE evidence_item SET status='confirmed', kind=:kind, title=:title, description=:description,
                    organization=:organization, start_date=:startDate, end_date=:endDate, updated_at=NOW()
                WHERE user_id=:owner AND id=:id AND status='suggested'
                RETURNING %s
                """.formatted(COLUMNS))
                .param("owner", owner).param("id", id).param("kind", request.kind())
                .param("title", request.title()).param("description", request.description())
                .param("organization", request.organization()).param("startDate", request.startDate())
                .param("endDate", request.endDate())
                .query((rs, n) -> item(rs)).single();
    }

    void closeCvSource(UUID owner, UUID cvVersionId) {
        jdbc.sql("""
                UPDATE evidence_item SET source_closed=TRUE, updated_at=NOW()
                WHERE user_id=:owner AND cv_version_id=:cv AND source_closed IS FALSE
                """).param("owner", owner).param("cv", cvVersionId).update();
    }

    void deleteUnconfirmed(UUID owner, UUID cvVersionId) {
        jdbc.sql("""
                DELETE FROM evidence_item
                WHERE user_id=:owner AND cv_version_id=:cv AND status <> 'confirmed'
                """).param("owner", owner).param("cv", cvVersionId).update();
    }

    void withdraw(UUID owner, UUID id) {
        int removed = jdbc.sql("""
                DELETE FROM evidence_item
                WHERE user_id=:owner AND id=:id AND status='confirmed' AND source_closed IS TRUE
                """).param("owner", owner).param("id", id).update();
        if (removed == 0) {
            jdbc.sql("""
                    UPDATE evidence_item SET status='rejected', updated_at=NOW()
                    WHERE user_id=:owner AND id=:id AND status='confirmed'
                    """).param("owner", owner).param("id", id).update();
        }
    }

    void reject(UUID owner, UUID id) {
        jdbc.sql("""
                UPDATE evidence_item SET status='rejected', updated_at=NOW()
                WHERE user_id=:owner AND id=:id AND status='suggested'
                """).param("owner", owner).param("id", id).update();
    }

    Optional<EvidenceDtos.Item> findVisible(UUID owner, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM evidence_item WHERE user_id=:owner AND id=:id"
                        + " AND (source_closed IS FALSE OR status = 'confirmed')")
                .param("owner", owner).param("id", id).query((rs, n) -> item(rs)).optional();
    }

    void deleteAll(UUID owner) {
        jdbc.sql("DELETE FROM evidence_item WHERE user_id=:owner").param("owner", owner).update();
    }

    private static EvidenceDtos.Item item(ResultSet rs) throws SQLException {
        return new EvidenceDtos.Item(
                rs.getObject("id", UUID.class),
                rs.getString("kind"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("organization"),
                rs.getString("start_date"),
                rs.getString("end_date"),
                rs.getString("source"),
                rs.getObject("cv_version_id", UUID.class),
                rs.getString("status"));
    }
}
