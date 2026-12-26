package com.nextora.workspace.cv;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class CvRepository {
    private static final String VIEW_COLUMNS = """
            id, lifecycle, file_name, content_type, label, parent_version_id, extraction_state, is_default,
            created_at, updated_at, deleted_at
            """;
    private final JdbcClient jdbc;

    CvRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    CvDtos.Available insert(UUID owner, long epoch, UUID id, UUID fileKey, String name, String label, UUID parent,
                            CvTextExtractor.Extraction extraction) {
        return jdbc.sql("""
                INSERT INTO cv_version (user_id, id, storage_epoch, file_key, file_name, content_type,
                                        label, parent_version_id, extraction_state, extracted_text)
                VALUES (:owner, :id, :epoch, :key, :name, :media, :label, :parent, :state, :text)
                RETURNING *
                """)
                .param("owner", owner).param("id", id).param("epoch", epoch).param("key", fileKey)
                .param("name", name).param("media", extraction.format().mediaType).param("label", label)
                .param("parent", parent).param("state", extraction.state()).param("text", extraction.text())
                .query((rs, n) -> available(rs)).single();
    }

    boolean referencesFile(UUID owner, long epoch, UUID key) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM cv_version WHERE user_id=:owner AND storage_epoch=:epoch AND file_key=:key)
                """).param("owner", owner).param("epoch", epoch).param("key", key).query(Boolean.class).single();
    }

    Optional<String> lifecycle(UUID owner, UUID id) {
        return jdbc.sql("SELECT lifecycle FROM cv_version WHERE user_id=:owner AND id=:id")
                .param("owner", owner).param("id", id).query(String.class).optional();
    }

    Optional<String> readyText(UUID owner, UUID id) {
        return jdbc.sql("""
                SELECT extracted_text FROM cv_version WHERE user_id=:owner AND id=:id
                    AND lifecycle IN ('active','archived') AND extraction_state='ready' AND extracted_text IS NOT NULL
                """).param("owner", owner).param("id", id).query(String.class).optional();
    }

    record FileRef(UUID key, long epoch, String name, String mediaType) {}

    FileRef file(UUID owner, UUID id) {
        return jdbc.sql("SELECT file_key, storage_epoch, file_name, content_type FROM cv_version WHERE user_id=:owner AND id=:id")
                .param("owner", owner).param("id", id)
                .query((rs, n) -> new FileRef(rs.getObject("file_key", UUID.class), rs.getLong("storage_epoch"),
                        rs.getString("file_name"), rs.getString("content_type"))).single();
    }

    void setDefault(UUID owner, UUID id) {
        jdbc.sql("UPDATE cv_version SET is_default=false, updated_at=NOW() WHERE user_id=:owner AND is_default")
                .param("owner", owner).update();
        if (id != null) {
            jdbc.sql("UPDATE cv_version SET is_default=true, updated_at=NOW() WHERE user_id=:owner AND id=:id")
                    .param("owner", owner).param("id", id).update();
        }
    }

    CvDtos.Available updateMetadata(UUID owner, UUID id, String label, String lifecycle) {
        return jdbc.sql("""
                UPDATE cv_version SET label=:label, lifecycle=:lifecycle, updated_at=NOW(),
                    is_default=(is_default AND :lifecycle='active')
                WHERE user_id=:owner AND id=:id RETURNING *
                """).param("label", label).param("lifecycle", lifecycle).param("owner", owner).param("id", id)
                .query((rs, n) -> available(rs)).single();
    }

    List<UUID> pendingAfter(UUID owner, UUID cursor) {
        return jdbc.sql("""
                SELECT id FROM cv_version WHERE user_id=:owner AND lifecycle='deletion_pending'
                    AND (CAST(:cursor AS UUID) IS NULL OR id>:cursor) ORDER BY id LIMIT 16
                """).param("owner", owner).param("cursor", cursor, Types.OTHER).query(UUID.class).list();
    }

    void markPending(UUID owner, UUID id) {
        jdbc.sql("""
                UPDATE cv_version SET lifecycle='deletion_pending', is_default=false, updated_at=NOW()
                WHERE user_id=:owner AND id=:id
                """).param("owner", owner).param("id", id).update();
    }

    void finishDeletion(UUID owner, UUID id) {
        jdbc.sql("""
                UPDATE cv_version SET parent_version_id=NULL, updated_at=NOW()
                WHERE user_id=:owner AND parent_version_id=:id
                """).param("owner", owner).param("id", id).update();
        jdbc.sql("""
                UPDATE cv_version SET lifecycle='deleted', deleted_at=NOW(), file_name=NULL, content_type=NULL,
                    file_key=NULL, storage_epoch=NULL, extracted_text=NULL, extraction_state=NULL, label=NULL,
                    parent_version_id=NULL, is_default=NULL, created_at=NULL, updated_at=NULL
                WHERE user_id=:owner AND id=:id AND lifecycle='deletion_pending'
                """).param("owner", owner).param("id", id).update();
    }

    List<CvDtos.View> list(UUID owner) {
        return jdbc.sql("SELECT " + VIEW_COLUMNS + " FROM cv_version WHERE user_id=:owner ORDER BY created_at DESC NULLS LAST, id DESC")
                .param("owner", owner).query((rs, n) -> view(rs)).list();
    }

    Optional<CvDtos.View> find(UUID owner, UUID id) {
        return jdbc.sql("SELECT " + VIEW_COLUMNS + " FROM cv_version WHERE user_id=:owner AND id=:id")
                .param("owner", owner).param("id", id).query((rs, n) -> view(rs)).optional();
    }

    record ExportRow(
            UUID id, String lifecycle, String fileName, String contentType, String label,
            UUID parentVersionId, Boolean isDefault, String extractionState, String extractedText,
            java.time.Instant createdAt, java.time.Instant updatedAt, java.time.Instant deletedAt,
            UUID fileKey, Long storageEpoch) {}

    List<ExportRow> exportRows(UUID owner) {
        return jdbc.sql("""
                        SELECT id, lifecycle, file_name, content_type, label, parent_version_id, is_default,
                            extraction_state, extracted_text, created_at, updated_at, deleted_at,
                            file_key, storage_epoch
                        FROM cv_version WHERE user_id=:owner
                        ORDER BY created_at NULLS LAST, id
                        """).param("owner", owner)
                .query((rs, n) -> new ExportRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("lifecycle"),
                        rs.getString("file_name"),
                        rs.getString("content_type"),
                        rs.getString("label"),
                        rs.getObject("parent_version_id", UUID.class),
                        rs.getObject("is_default", Boolean.class),
                        rs.getString("extraction_state"),
                        rs.getString("extracted_text"),
                        instant(rs.getTimestamp("created_at")),
                        instant(rs.getTimestamp("updated_at")),
                        instant(rs.getTimestamp("deleted_at")),
                        rs.getObject("file_key", UUID.class),
                        rs.getObject("storage_epoch", Long.class)))
                .list();
    }

    Optional<FileRef> availableFile(UUID owner, UUID id) {
        return jdbc.sql("""
                        SELECT file_key, storage_epoch, file_name, content_type FROM cv_version
                        WHERE user_id=:owner AND id=:id AND lifecycle IN ('active','archived')
                        """).param("owner", owner).param("id", id)
                .query((rs, n) -> new FileRef(
                        rs.getObject("file_key", UUID.class), rs.getLong("storage_epoch"),
                        rs.getString("file_name"), rs.getString("content_type")))
                .optional();
    }

    private static java.time.Instant instant(java.sql.Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    void deleteAll(UUID owner) {
        jdbc.sql("DELETE FROM cv_version WHERE user_id=:owner").param("owner", owner).update();
    }

    private static CvDtos.View view(ResultSet rs) throws SQLException {
        return switch (rs.getString("lifecycle")) {
            case "deletion_pending" -> new CvDtos.Pending(rs.getObject("id", UUID.class));
            case "deleted" -> new CvDtos.Deleted(rs.getObject("id", UUID.class), rs.getTimestamp("deleted_at").toInstant());
            default -> available(rs);
        };
    }

    private static CvDtos.Available available(ResultSet rs) throws SQLException {
        return new CvDtos.Available(rs.getObject("id", UUID.class), rs.getString("lifecycle"),
                rs.getString("file_name"), rs.getString("content_type"), rs.getString("label"),
                rs.getObject("parent_version_id", UUID.class), rs.getString("extraction_state"),
                rs.getBoolean("is_default"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
