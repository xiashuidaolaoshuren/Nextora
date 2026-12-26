package com.nextora.workspace.common;

import com.nextora.workspace.common.api.ConflictException;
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
        return lockAndRun(work);
    }

    /** A provider continuation may observe reset as a terminal no-op instead of an error. */
    @Transactional
    public <T> java.util.Optional<T> inAttemptTransaction(Supplier<T> work) {
        try {
            return java.util.Optional.ofNullable(lockAndRun(work));
        } catch (ConflictException e) {
            if ("WORKSPACE_DELETION_PENDING".equals(e.code()) || "WORKSPACE_CHANGED".equals(e.code())) {
                return java.util.Optional.empty();
            }
            throw e;
        }
    }

    private <T> T lockAndRun(Supplier<T> work) {
        UUID userId = currentUser.userId();
        WorkspaceState locked = jdbc.sql("SELECT epoch, purge_pending FROM workspace_state WHERE user_id = :id FOR UPDATE")
                .param("id", userId)
                .query((rs, n) -> new WorkspaceState(rs.getLong("epoch"), rs.getBoolean("purge_pending")))
                .single();
        if (locked.purgePending()) {
            throw new ConflictException("WORKSPACE_DELETION_PENDING");
        }
        RequestGeneration.Stamp stamp = RequestGeneration.current();
        if (stamp != null && (stamp.pending() || stamp.generation() != locked.generation())) {
            throw new ConflictException("WORKSPACE_CHANGED");
        }
        return work.get();
    }

    public long currentEpoch() {
        UUID userId = currentUser.userId();
        return jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id = :id")
                .param("id", userId)
                .query(Long.class)
                .single();
    }

    @Transactional
    public boolean inPendingPurge(UUID owner, long generation, Runnable work) {
        if (!currentUser.userId().equals(owner)) return false;
        WorkspaceState locked = jdbc.sql("SELECT epoch, purge_pending FROM workspace_state WHERE user_id = :id FOR UPDATE")
                .param("id", owner)
                .query((rs, n) -> new WorkspaceState(rs.getLong("epoch"), rs.getBoolean("purge_pending")))
                .single();
        if (!locked.purgePending() || locked.generation() != generation) return false;
        work.run();
        return true;
    }

    public WorkspaceState state() {
        UUID userId = currentUser.userId();
        return jdbc.sql("SELECT epoch, purge_pending FROM workspace_state WHERE user_id = :id")
                .param("id", userId)
                .query((rs, n) -> new WorkspaceState(rs.getLong("epoch"), rs.getBoolean("purge_pending")))
                .single();
    }

    public record WorkspaceState(long generation, boolean purgePending) {}
}
