package com.nextora.workspace;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@Testcontainers
class WorkspacePurgeRecoveryTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");
    @TempDir
    Path root;

    private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @BeforeEach
    void cleanState() throws Exception {
        try (ConfigurableApplicationContext app = start()) {
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            jdbc.sql("DELETE FROM llm_action WHERE user_id=:owner").param("owner", OWNER).update();
        }
        try (var connection = java.sql.DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var sql = connection.createStatement()) {
            sql.execute("UPDATE workspace_state SET purge_pending=FALSE, epoch=1 WHERE user_id='" + OWNER + "'");
        }
    }

    @Test
    void purgeDeletesAllOwnedRowsAtomicallyAndKeepsIdentityAndForeignData() throws Exception {
        UUID other = UUID.randomUUID();
        UUID foreignJob = UUID.randomUUID();
        try (ConfigurableApplicationContext app = start()) {
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            long old = jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:owner")
                    .param("owner", OWNER).query(Long.class).single();
            seedOwnedRows(jdbc);
            jdbc.sql("INSERT INTO candidate(id) VALUES (:id)").param("id", other).update();
            jdbc.sql("INSERT INTO job(user_id,id,status,raw_text) VALUES (:u,:id,'manual','Foreign text')")
                    .param("u", other).param("id", foreignJob).update();
            jdbc.sql("UPDATE workspace_state SET epoch=:next, purge_pending=TRUE, confirmed_evidence_revision=9 WHERE user_id=:owner")
                    .param("next", old + 1).param("owner", OWNER).update();
            var purge = app.getBean(com.nextora.workspace.workspace.WorkspacePurgeService.class);
            try {
                assertThat(purge.runPendingPurge(OWNER, old)).isFalse();
                assertThat(count(jdbc, "job", OWNER)).isEqualTo(1);
                try (var connection = java.sql.DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                     var sql = connection.createStatement()) {
                    sql.execute("CREATE OR REPLACE FUNCTION t12b_fail_job_delete() RETURNS trigger AS $$ "
                            + "BEGIN RAISE EXCEPTION 'forced job delete failure'; END; $$ LANGUAGE plpgsql");
                    sql.execute("CREATE TRIGGER t12b_fail_job_delete BEFORE DELETE ON job FOR EACH ROW "
                            + "EXECUTE FUNCTION t12b_fail_job_delete()");
                }
                assertThat(purge.runPendingPurge(OWNER, old + 1)).isFalse();
                assertThat(count(jdbc, "job", OWNER)).isEqualTo(1);
                assertThat(count(jdbc, "application", OWNER)).isEqualTo(1);
                assertThat(count(jdbc, "evidence_item", OWNER)).isEqualTo(1);
                assertThat(count(jdbc, "cv_version", OWNER)).isEqualTo(1);
                assertThat(jdbc.sql("SELECT purge_pending FROM workspace_state WHERE user_id=:owner")
                        .param("owner", OWNER).query(Boolean.class).single()).isTrue();
                try (var connection = java.sql.DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                     var sql = connection.createStatement()) {
                    sql.execute("DROP TRIGGER IF EXISTS t12b_fail_job_delete ON job");
                    sql.execute("DROP FUNCTION IF EXISTS t12b_fail_job_delete()");
                }
                assertThat(purge.runPendingPurge(OWNER, old + 1)).isTrue();
                for (String table : new String[]{"application", "application_status_event",
                        "application_action_receipt", "evidence_item", "cv_version", "job",
                        "llm_action", "llm_call_log", "candidate_profile", "candidate_language"}) {
                    assertThat(count(jdbc, table, OWNER)).as(table).isZero();
                }
                assertThat(jdbc.sql("SELECT COUNT(*) FROM candidate WHERE id=:owner")
                        .param("owner", OWNER).query(Long.class).single()).isEqualTo(1);
                var state = jdbc.sql("SELECT epoch, purge_pending, confirmed_evidence_revision FROM workspace_state WHERE user_id=:owner")
                        .param("owner", OWNER).query().singleRow();
                assertThat(((Number) state.get("epoch")).longValue()).isEqualTo(old + 1);
                assertThat(state.get("purge_pending")).isEqualTo(false);
                assertThat(((Number) state.get("confirmed_evidence_revision")).longValue()).isZero();
                assertThat(jdbc.sql("SELECT COUNT(*) FROM job WHERE user_id=:u").param("u", other)
                        .query(Long.class).single()).isEqualTo(1);
            } finally {
                try (var connection = java.sql.DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                     var sql = connection.createStatement()) {
                    sql.execute("DROP TRIGGER IF EXISTS t12b_fail_job_delete ON job");
                    sql.execute("DROP FUNCTION IF EXISTS t12b_fail_job_delete()");
                    sql.execute("DELETE FROM candidate WHERE id='" + other + "'");
                    sql.execute("UPDATE workspace_state SET purge_pending=FALSE, epoch=" + old
                            + ", confirmed_evidence_revision=0 WHERE user_id='" + OWNER + "'");
                }
            }
        }
    }

    private static long count(JdbcClient jdbc, String table, UUID owner) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE user_id=:owner")
                .param("owner", owner).query(Long.class).single();
    }

    private static void seedOwnedRows(JdbcClient jdbc) {
        UUID job = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        UUID action = UUID.randomUUID();
        UUID llmAction = UUID.randomUUID();
        jdbc.sql("INSERT INTO job(user_id,id,status,raw_text) VALUES (:u,:id,'manual','Private job')")
                .param("u", OWNER).param("id", job).update();
        jdbc.sql("INSERT INTO application(user_id,id,job_id,status,status_revision) VALUES (:u,:id,:job,'applied',1)")
                .param("u", OWNER).param("id", appId).param("job", job).update();
        jdbc.sql("""
                        INSERT INTO application_status_event
                            (user_id, application_id, id, action_id, from_status, to_status, occurred_at, status_revision)
                        VALUES (:u,:app,:id,:action,'saved','applied',NOW(),1)
                        """).param("u", OWNER).param("app", appId).param("id", event).param("action", action).update();
        jdbc.sql("""
                        INSERT INTO application_action_receipt
                            (user_id, application_id, action_id, intent_hash, event_id)
                        VALUES (:u,:app,:action,'hash',:event)
                        """).param("u", OWNER).param("app", appId).param("action", action).param("event", event).update();
        jdbc.sql("""
                        INSERT INTO evidence_item
                            (user_id,id,kind,title,description,source,status)
                        VALUES (:u,:id,'skill','Synthetic skill','Built something','manual','confirmed')
                        """).param("u", OWNER).param("id", UUID.randomUUID()).update();
        jdbc.sql("""
                        INSERT INTO cv_version(user_id,id,lifecycle,is_default,deleted_at,created_at,updated_at)
                        VALUES (:u,:id,'deleted',NULL,NOW(),NULL,NULL)
                        """).param("u", OWNER).param("id", UUID.randomUUID()).update();
        jdbc.sql("INSERT INTO candidate_profile(user_id, full_time_experience_months) VALUES (:u, 0)")
                .param("u", OWNER).update();
        jdbc.sql("INSERT INTO candidate_language(user_id, position, language, level) VALUES (:u,0,'english','fluent')")
                .param("u", OWNER).update();
        jdbc.sql("""
                        INSERT INTO llm_action
                            (id,user_id,purpose,action_id,target_id,epoch,intent_fingerprint,disposition)
                        VALUES (:id,:u,'extract_job',:actionId,:target,1,'fingerprint','completed')
                        """).param("id", llmAction).param("u", OWNER).param("actionId", UUID.randomUUID())
                .param("target", job).update();
        jdbc.sql("""
                        INSERT INTO llm_call_log
                            (id,user_id,llm_action_id,attempt_ordinal,purpose,provider,model,prompt_template_version,latency_ms,outcome)
                        VALUES (:id,:u,:llm,1,'extract_job','Anthropic','claude-opus-5-5','v1',12,'completed')
                        """).param("id", UUID.randomUUID()).param("u", OWNER).param("llm", llmAction).update();
    }

    @Test
    void pendingPurgeResumesAutomaticallyAfterRestartAndRetriesTransientFailure() throws Exception {
        UUID other = UUID.randomUUID();
        UUID foreignJob = UUID.randomUUID();
        long old;
        try (ConfigurableApplicationContext app = start()) {
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            old = jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:owner")
                    .param("owner", OWNER).query(Long.class).single();
            seedOwnedRows(jdbc);
            jdbc.sql("INSERT INTO candidate(id) VALUES (:id)").param("id", other).update();
            jdbc.sql("INSERT INTO job(user_id,id,status,raw_text) VALUES (:u,:id,'manual','Foreign retained')")
                    .param("u", other).param("id", foreignJob).update();
            Path oldFiles = Files.createDirectories(root.resolve("files").resolve(OWNER.toString()).resolve("9"));
            Files.writeString(oldFiles.resolve("orphan.cv"), "old bytes");
            Path oldScratch = Files.createDirectories(
                    root.resolve("scratch").resolve(OWNER.toString()).resolve("9").resolve("cv-parse-dead"));
            Files.writeString(oldScratch.resolve("result"), "old extracted text");
            jdbc.sql("UPDATE workspace_state SET epoch=:next, purge_pending=TRUE, confirmed_evidence_revision=4 WHERE user_id=:owner")
                    .param("next", old + 1).param("owner", OWNER).update();
        }
        Path foreignFile = Files.createDirectories(root.resolve("files").resolve(other.toString()).resolve("1"))
                .resolve("keep.cv");
        Files.writeString(foreignFile, "foreign bytes");
        try (var connection = java.sql.DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var sql = connection.createStatement()) {
            sql.execute("CREATE OR REPLACE FUNCTION t12b_fail_restart_delete() RETURNS trigger AS $$ "
                    + "BEGIN RAISE EXCEPTION 'transient restart failure'; END; $$ LANGUAGE plpgsql");
            sql.execute("CREATE TRIGGER t12b_fail_restart_delete BEFORE DELETE ON job FOR EACH ROW "
                    + "EXECUTE FUNCTION t12b_fail_restart_delete()");
        }
        try {
            try (ConfigurableApplicationContext restarted = start("--nextora.workspace.purge-scheduler=true")) {
                JdbcClient jdbc = restarted.getBean(JdbcClient.class);
                org.awaitility.Awaitility.await().during(java.time.Duration.ofMillis(2500))
                        .atMost(java.time.Duration.ofSeconds(5)).untilAsserted(() ->
                                assertThat(jdbc.sql("SELECT purge_pending FROM workspace_state WHERE user_id=:owner")
                                        .param("owner", OWNER).query(Boolean.class).single()).isTrue());
                assertThat(jdbc.sql("SELECT COUNT(*) FROM job WHERE user_id=:owner")
                        .param("owner", OWNER).query(Long.class).single()).isEqualTo(1);
                try (var connection = java.sql.DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                     var sql = connection.createStatement()) {
                    sql.execute("DROP TRIGGER IF EXISTS t12b_fail_restart_delete ON job");
                    sql.execute("DROP FUNCTION IF EXISTS t12b_fail_restart_delete()");
                }
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).untilAsserted(() -> {
                    assertThat(jdbc.sql("SELECT purge_pending FROM workspace_state WHERE user_id=:owner")
                            .param("owner", OWNER).query(Boolean.class).single()).isFalse();
                });
                assertThat(jdbc.sql("SELECT COUNT(*) FROM job WHERE user_id=:owner")
                        .param("owner", OWNER).query(Long.class).single()).isZero();
                assertThat(root.resolve("files").resolve(OWNER.toString())).doesNotExist();
                assertThat(root.resolve("scratch").resolve(OWNER.toString())).doesNotExist();
                assertThat(foreignFile).exists();
                assertThat(jdbc.sql("SELECT COUNT(*) FROM job WHERE user_id=:u").param("u", other)
                        .query(Long.class).single()).isEqualTo(1);

                int port = ((org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext)
                        restarted).getWebServer().getPort();
                var client = org.springframework.web.client.RestClient.builder()
                        .baseUrl("http://localhost:" + port).build();
                var create = client.post().uri("/api/v1/jobs")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .body("{\"rawText\":\"Fresh reusable workspace job\",\"fields\":{\"title\":\"Fresh role\"}}")
                        .retrieve().toEntity(String.class);
                assertThat(create.getStatusCode().value()).isEqualTo(201);
                var status = client.get().uri("/api/v1/workspace/delete-all")
                        .retrieve().toEntity(String.class);
                var statusBody = restarted.getBean(tools.jackson.databind.ObjectMapper.class)
                        .readTree(status.getBody());
                assertThat(statusBody.get("state").asString()).isEqualTo("ready");
                assertThat(statusBody.get("generation").asString()).isEqualTo(Long.toString(old + 1));
                var jobs = restarted.getBean(com.nextora.workspace.job.JobService.class).list();
                assertThat(jobs).extracting(com.nextora.workspace.job.JobDtos.JobSummary::title)
                        .containsExactly("Fresh role");
            }
        } finally {
            try (var connection = java.sql.DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("DROP TRIGGER IF EXISTS t12b_fail_restart_delete ON job");
                sql.execute("DROP FUNCTION IF EXISTS t12b_fail_restart_delete()");
                sql.execute("DELETE FROM candidate WHERE id='" + other + "'");
                sql.execute("UPDATE workspace_state SET purge_pending=FALSE, epoch=" + old
                        + ", confirmed_evidence_revision=0 WHERE user_id='" + OWNER + "'");
            }
        }
    }

    @Test
    void pendingWorkspaceBootsWithoutOrdinaryCvReconciliation() throws Exception {
        try (ConfigurableApplicationContext app = start()) {
            app.getBean(JdbcClient.class).sql(
                    "UPDATE workspace_state SET purge_pending=TRUE WHERE user_id=:owner")
                    .param("owner", OWNER).update();
        }
        Path invalidOwnerPath = Files.createDirectories(root.resolve("files"))
                .resolve(OWNER.toString());
        Files.writeString(invalidOwnerPath, "not a directory");
        Path blockingScratch = Files.createDirectories(root.resolve("scratch")).resolve(OWNER.toString());
        Files.writeString(blockingScratch, "not a directory");
        try {
            assertThatCode(() -> {
                try (ConfigurableApplicationContext restarted = start()) {
                    assertThat(restarted.getBean(JdbcClient.class).sql(
                                    "SELECT purge_pending FROM workspace_state WHERE user_id=:owner")
                            .param("owner", OWNER).query(Boolean.class).single()).isTrue();
                }
            }).doesNotThrowAnyException();
        } finally {
            Files.deleteIfExists(invalidOwnerPath);
            Files.deleteIfExists(blockingScratch);
            try (var connection = java.sql.DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("UPDATE workspace_state SET purge_pending=FALSE WHERE user_id='" + OWNER + "'");
            }
        }
    }

    @Test
    void pendingWorkspaceRestartDoesNotRewriteInterruptedProviderActions() {
        UUID actionRow = UUID.randomUUID();
        UUID callRow = UUID.randomUUID();
        try (ConfigurableApplicationContext app = start()) {
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            jdbc.sql("UPDATE workspace_state SET purge_pending=TRUE WHERE user_id=:owner")
                    .param("owner", OWNER).update();
            jdbc.sql("""
                            INSERT INTO llm_action
                                (id, user_id, purpose, action_id, target_id, epoch, intent_fingerprint, disposition)
                            VALUES (:id, :owner, 'extract_job', :actionId, :target, 1, 'fingerprint', 'reserved')
                            """).param("id", actionRow).param("owner", OWNER)
                    .param("actionId", UUID.randomUUID()).param("target", UUID.randomUUID()).update();
            jdbc.sql("""
                            INSERT INTO llm_call_log
                                (id, user_id, llm_action_id, attempt_ordinal, purpose, provider, model,
                                 prompt_template_version, latency_ms, outcome)
                            VALUES (:id, :owner, :actionRow, 1, 'extract_job', 'Anthropic', 'claude-opus-5-5',
                                    'v1', 0, 'started')
                            """).param("id", callRow).param("owner", OWNER).param("actionRow", actionRow).update();
        }
        try (ConfigurableApplicationContext restarted = start()) {
            JdbcClient jdbc = restarted.getBean(JdbcClient.class);
            assertThat(jdbc.sql("SELECT disposition FROM llm_action WHERE id=:id").param("id", actionRow)
                    .query(String.class).single()).isEqualTo("reserved");
            assertThat(jdbc.sql("SELECT outcome FROM llm_call_log WHERE id=:id").param("id", callRow)
                    .query(String.class).single()).isEqualTo("started");
            jdbc.sql("UPDATE workspace_state SET purge_pending=FALSE WHERE user_id=:owner")
                    .param("owner", OWNER).update();
        }
    }

    @Test
    void indeterminateOriginalStorageLookupKeepsPurgePendingUntilRecovery() throws Exception {
        assertIndeterminateOwnerLookupKeepsPurgePending(false);
    }

    @Test
    void indeterminateParserScratchLookupKeepsPurgePendingUntilRecovery() throws Exception {
        assertIndeterminateOwnerLookupKeepsPurgePending(true);
    }

    private void assertIndeterminateOwnerLookupKeepsPurgePending(boolean scratch) throws Exception {
        try (ConfigurableApplicationContext app = start()) {
            JdbcClient jdbc = app.getBean(JdbcClient.class);
            long old = jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:owner")
                    .param("owner", OWNER).query(Long.class).single();
            UUID job = UUID.randomUUID();
            jdbc.sql("INSERT INTO job(user_id,id,status,raw_text) VALUES (:u,:id,'manual','Private pending job')")
                    .param("u", OWNER).param("id", job).update();
            Path ownerDir = scratch
                    ? Files.createDirectories(root.resolve("scratch").resolve(OWNER.toString()))
                    : Files.createDirectories(root.resolve("files").resolve(OWNER.toString()));
            Path kept = scratch
                    ? Files.writeString(Files.createDirectories(
                            ownerDir.resolve("9").resolve("cv-parse-dead")).resolve("result"), "old extracted text")
                    : Files.write(Files.createDirectories(ownerDir.resolve("9")).resolve("orphan.cv"),
                            new byte[]{1, 2, 3});
            long next = old + 1;
            try {
                jdbc.sql("UPDATE workspace_state SET epoch=:next, purge_pending=TRUE WHERE user_id=:owner")
                        .param("next", next).param("owner", OWNER).update();
                var purge = app.getBean(com.nextora.workspace.workspace.WorkspacePurgeService.class);
                try (var mocked = org.mockito.Mockito.mockStatic(
                        Files.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
                    mocked.when(() -> Files.exists(org.mockito.ArgumentMatchers.eq(ownerDir),
                            org.mockito.ArgumentMatchers.any(java.nio.file.LinkOption[].class))).thenReturn(false);
                    mocked.when(() -> Files.readAttributes(org.mockito.ArgumentMatchers.eq(ownerDir),
                            org.mockito.ArgumentMatchers.eq(java.nio.file.attribute.BasicFileAttributes.class),
                            org.mockito.ArgumentMatchers.any(java.nio.file.LinkOption[].class)))
                            .thenThrow(new java.nio.file.AccessDeniedException(ownerDir.toString()));
                    assertThat(purge.runPendingPurge(OWNER, next)).isFalse();
                }
                assertThat(kept).exists();
                assertThat(jdbc.sql("SELECT purge_pending FROM workspace_state WHERE user_id=:owner")
                        .param("owner", OWNER).query(Boolean.class).single()).isTrue();
                assertThat(count(jdbc, "job", OWNER)).isEqualTo(1);
                assertThat(purge.runPendingPurge(OWNER, next)).isTrue();
                assertThat(kept).doesNotExist();
                assertThat(jdbc.sql("SELECT purge_pending FROM workspace_state WHERE user_id=:owner")
                        .param("owner", OWNER).query(Boolean.class).single()).isFalse();
            } finally {
                jdbc.sql("DELETE FROM job WHERE user_id=:owner").param("owner", OWNER).update();
                jdbc.sql("UPDATE workspace_state SET epoch=:old, purge_pending=FALSE WHERE user_id=:owner")
                        .param("old", old).param("owner", OWNER).update();
            }
        }
    }

    private ConfigurableApplicationContext start(String... extra) {
        var args = new java.util.ArrayList<>(java.util.List.of("--server.port=0",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--nextora.cv.root=" + root.resolve("files"),
                "--nextora.cv.scratch=" + root.resolve("scratch"),
                "--ANTHROPIC_API_KEY=", "--ANTHROPIC_MODEL=claude-opus-5-5",
                "--NEXTORA_LLM_PROVIDER=anthropic"));
        if (java.util.Arrays.stream(extra).noneMatch(arg -> arg.startsWith("--nextora.workspace.purge-scheduler="))) {
            args.add("--nextora.workspace.purge-scheduler=false");
        }
        args.addAll(java.util.List.of(extra));
        return new SpringApplicationBuilder(WorkspaceApplication.class).run(args.toArray(String[]::new));
    }
}
