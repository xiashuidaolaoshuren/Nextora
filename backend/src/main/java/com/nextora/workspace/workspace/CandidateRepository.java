package com.nextora.workspace.workspace;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class CandidateRepository {

    private final JdbcClient jdbc;

    public CandidateRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean exists(UUID userId) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM candidate WHERE id = :id")
                .param("id", userId)
                .query(Long.class)
                .single();
        return count > 0;
    }

    public Optional<Long> findEpoch(UUID userId) {
        return jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id = :id")
                .param("id", userId)
                .query(Long.class)
                .optional();
    }
}
