package com.nextora.workspace.llm;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
class LlmActionRepository {
    private final JdbcClient jdbc;

    LlmActionRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    record Reserved(UUID id, UUID targetId, String fingerprint, String disposition) {}

    Optional<Reserved> find(UUID owner, String purpose, UUID actionId) {
        return jdbc.sql("""
                        SELECT id, target_id, intent_fingerprint, disposition FROM llm_action
                        WHERE user_id = :owner AND purpose = :purpose AND action_id = :action
                        """)
                .param("owner", owner).param("purpose", purpose).param("action", actionId)
                .query((rs, row) -> new Reserved(rs.getObject("id", UUID.class),
                        rs.getObject("target_id", UUID.class), rs.getString("intent_fingerprint"),
                        rs.getString("disposition"))).optional();
    }

    UUID reserve(UUID owner, String purpose, UUID actionId, UUID targetId, long epoch, String fingerprint) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO llm_action
                            (id, user_id, purpose, action_id, target_id, epoch, intent_fingerprint, disposition)
                        VALUES (:id, :owner, :purpose, :action, :target, :epoch, :fingerprint, 'reserved')
                        """)
                .param("id", id).param("owner", owner).param("purpose", purpose).param("action", actionId)
                .param("target", targetId).param("epoch", epoch).param("fingerprint", fingerprint).update();
        return id;
    }

    List<LlmCallLog> callLog(UUID owner) {
        return jdbc.sql("""
                        SELECT id, purpose, provider, model, attempt_ordinal, prompt_template_version,
                            input_tokens, output_tokens, latency_ms, outcome, error_kind, created_at
                        FROM llm_call_log WHERE user_id = :owner ORDER BY created_at, id
                        """).param("owner", owner)
                .query((rs, row) -> new LlmCallLog(rs.getObject("id", UUID.class), rs.getString("purpose"),
                        rs.getString("provider"), rs.getString("model"), rs.getInt("attempt_ordinal"),
                        rs.getString("prompt_template_version"), rs.getObject("input_tokens", Integer.class),
                        rs.getObject("output_tokens", Integer.class), rs.getLong("latency_ms"), rs.getString("outcome"),
                        rs.getString("error_kind"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    boolean isReserved(UUID owner, UUID action, long epoch) {
        return jdbc.sql("""
                        SELECT EXISTS(SELECT 1 FROM llm_action WHERE user_id = :owner AND id = :action
                            AND epoch = :epoch AND disposition = 'reserved')
                        """).param("owner", owner).param("action", action).param("epoch", epoch)
                .query(Boolean.class).single();
    }

    Map<UUID, FitActionMetadata> fitActionMetadata(UUID owner, Collection<UUID> actionIds) {
        if (actionIds.isEmpty()) return Map.of();
        Map<UUID, FitActionMetadata> found = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT a.action_id, a.target_id, a.disposition,
                            (SELECT l.id FROM llm_call_log l
                             WHERE l.user_id = a.user_id AND l.llm_action_id = a.id
                             ORDER BY l.attempt_ordinal DESC LIMIT 1) AS latest_call_id
                        FROM llm_action a
                        WHERE a.user_id = :owner AND a.purpose = 'map_requirements'
                        """)
                .param("owner", owner)
                .query((rs, row) -> {
                    UUID actionId = rs.getObject("action_id", UUID.class);
                    return new FitActionMetadata(actionId, rs.getObject("target_id", UUID.class),
                            rs.getString("disposition"), rs.getObject("latest_call_id", UUID.class));
                })
                .list()
                .forEach(metadata -> {
                    if (actionIds.contains(metadata.actionId())) found.put(metadata.actionId(), metadata);
                });
        return Map.copyOf(found);
    }

    UUID latestCallId(UUID owner, UUID actionRowId) {
        return jdbc.sql("""
                        SELECT id FROM llm_call_log WHERE user_id = :owner AND llm_action_id = :action
                        ORDER BY attempt_ordinal DESC LIMIT 1
                        """)
                .param("owner", owner).param("action", actionRowId).query(UUID.class).optional().orElse(null);
    }

    UUID startAttempt(UUID owner, UUID action, String purpose, String provider, String model, int ordinal) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO llm_call_log (id, user_id, llm_action_id, attempt_ordinal, purpose, provider,
                            model, prompt_template_version, latency_ms, outcome)
                        VALUES (:id, :owner, :action, :ordinal, :purpose, :provider, :model, :version, 0, 'started')
                        """)
                .param("id", id).param("owner", owner).param("action", action).param("ordinal", ordinal)
                .param("purpose", purpose).param("provider", provider).param("model", model)
                .param("version", TaskTemplates.VERSION).update();
        return id;
    }

    void finishAttempt(UUID owner, UUID id, Integer input, Integer output, long latency,
                       String outcome, String error) {
        jdbc.sql("""
                        UPDATE llm_call_log SET input_tokens = :input, output_tokens = :output, latency_ms = :latency,
                            outcome = :outcome, error_kind = :error, updated_at = NOW()
                        WHERE id = :id AND user_id = :owner AND outcome = 'started'
                        """)
                .param("input", input).param("output", output).param("latency", latency)
                .param("outcome", outcome).param("error", error).param("id", id).param("owner", owner).update();
    }

    void interruptOpenActions(UUID owner, long epoch) {
        jdbc.sql("""
                        UPDATE llm_call_log AS log SET outcome = 'interrupted', error_kind = 'INTERRUPTED', updated_at = NOW()
                        FROM llm_action AS act WHERE act.user_id = :owner AND act.epoch = :epoch
                            AND act.disposition = 'reserved' AND log.user_id = act.user_id
                            AND log.llm_action_id = act.id AND log.outcome = 'started'
                        """).param("owner", owner).param("epoch", epoch).update();
        jdbc.sql("""
                        UPDATE llm_action SET disposition = 'interrupted', updated_at = NOW()
                        WHERE user_id = :owner AND epoch = :epoch AND disposition = 'reserved'
                        """).param("owner", owner).param("epoch", epoch).update();
    }

    void deleteAll(UUID owner) {
        jdbc.sql("DELETE FROM llm_action WHERE user_id = :owner").param("owner", owner).update();
    }

    void finishAction(UUID owner, UUID id, String disposition) {
        jdbc.sql("""
                        UPDATE llm_action SET disposition = :disposition, updated_at = NOW()
                        WHERE id = :id AND user_id = :owner AND disposition = 'reserved'
                        """)
                .param("disposition", disposition).param("id", id).param("owner", owner).update();
    }
}
