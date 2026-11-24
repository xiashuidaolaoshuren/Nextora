package com.nextora.workspace.common;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.function.Supplier;

@Component
public class OwnerWorkGate {

    private final CurrentUser currentUser;
    private final JdbcClient jdbc;

    public OwnerWorkGate(CurrentUser currentUser, JdbcClient jdbc) {
        this.currentUser = currentUser;
        this.jdbc = jdbc;
    }

    @Transactional
    public <T> T inOwnerTransaction(Supplier<T> work) {
        UUID userId = currentUser.userId();
        jdbc.sql("SELECT user_id FROM workspace_state WHERE user_id = :id FOR UPDATE")
                .param("id", userId)
                .query(UUID.class)
                .single();
        return work.get();
    }

    public long currentEpoch() {
        UUID userId = currentUser.userId();
        return jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id = :id")
                .param("id", userId)
                .query(Long.class)
                .single();
    }
}
