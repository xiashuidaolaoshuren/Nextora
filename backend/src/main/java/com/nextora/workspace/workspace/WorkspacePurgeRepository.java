package com.nextora.workspace.workspace;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
class WorkspacePurgeRepository {

    private final JdbcClient jdbc;

    WorkspacePurgeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    int finish(UUID owner, long generation) {
        return jdbc.sql("""
                        UPDATE workspace_state
                        SET purge_pending = FALSE, confirmed_evidence_revision = 0, updated_at = NOW()
                        WHERE user_id = :owner AND epoch = :generation AND purge_pending = TRUE
                        """)
                .param("owner", owner)
                .param("generation", generation)
                .update();
    }

    int begin(UUID owner, long generation) {
        return jdbc.sql("""
                        UPDATE workspace_state
                        SET epoch = epoch + 1, purge_pending = TRUE, updated_at = NOW()
                        WHERE user_id = :owner AND epoch = :generation AND purge_pending = FALSE
                        """)
                .param("owner", owner)
                .param("generation", generation)
                .update();
    }
}
