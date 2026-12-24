package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class JobExtractionPersistenceTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;

    private RestClient client() { return RestClient.builder().baseUrl("http://localhost:" + port).build(); }

    @Test
    void explicitScalarClearRemainsCandidateOwnedAfterReload() throws Exception {
        String created = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"Keep\",\"district\":\"Central\"}}")
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(json.readTree(created).get("job").get("id").asString());

        client().patch().uri("/api/v1/jobs/" + jobId).contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"district\":null}}").retrieve().toBodilessEntity();

        JsonNode reloaded = json.readTree(client().get().uri("/api/v1/jobs/" + jobId)
                .retrieve().toEntity(String.class).getBody());
        assertThat(reloaded.get("title").asString()).isEqualTo("Keep");
        assertThat(reloaded.get("district").isNull()).isTrue();
        assertThat(reloaded.get("fieldOrigins").get("district").asString()).isEqualTo("manual");
        assertThat(reloaded.get("fieldOrigins").get("title").asString()).isEqualTo("manual");
    }

    @Test
    void upgradeBackfillsOnlyManualChildFamiliesAndRespectsOwners() {
        jdbc.sql("DROP SCHEMA IF EXISTS upgrade_v11 CASCADE").update();
        var flyway = org.flywaydb.core.Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .schemas("upgrade_v11").locations("classpath:db/migration");
        flyway.target("11").load().migrate();
        UUID owner = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID second = UUID.randomUUID();
        UUID manualJob = UUID.randomUUID();
        UUID extractedJob = UUID.randomUUID();
        UUID secondManualJob = UUID.randomUUID();
        jdbc.sql("INSERT INTO upgrade_v11.candidate (id) VALUES (:id)").param("id", second).update();
        jdbc.sql("INSERT INTO upgrade_v11.job (user_id,id,status,field_origins) VALUES (:u,:id,'manual','{}'::jsonb)")
                .param("u", owner).param("id", manualJob).update();
        jdbc.sql("INSERT INTO upgrade_v11.job (user_id,id,status,field_origins) VALUES (:u,:id,'needs_review','{}'::jsonb)")
                .param("u", owner).param("id", extractedJob).update();
        jdbc.sql("INSERT INTO upgrade_v11.job (user_id,id,status,field_origins) VALUES (:u,:id,'manual','{}'::jsonb)")
                .param("u", second).param("id", secondManualJob).update();
        for (var row : java.util.List.of(
                new Object[]{manualJob, owner, "manual", "languageRequirements"},
                new Object[]{manualJob, owner, "user_edited", "workRightsRestrictions"},
                new Object[]{manualJob, owner, "manual", "graduationConditions"},
                new Object[]{manualJob, owner, "manual", "experienceCaps"},
                new Object[]{manualJob, owner, "manual", "requirements"},
                new Object[]{extractedJob, owner, "extracted", "languageRequirements"},
                new Object[]{extractedJob, owner, "extracted", "workRightsRestrictions"},
                new Object[]{extractedJob, owner, "extracted", "graduationConditions"},
                new Object[]{extractedJob, owner, "extracted", "experienceCaps"},
                new Object[]{extractedJob, owner, "extracted", "requirements"},
                new Object[]{secondManualJob, second, "manual", "requirements"})) {
            insertLegacyChild((UUID) row[0], (UUID) row[1], (String) row[2], (String) row[3]);
        }
        jdbc.sql("UPDATE upgrade_v11.job SET field_origins = CASE WHEN id=:extracted "
                + "THEN '{\"title\":\"manual\",\"requirements\":\"extracted\"}'::jsonb ELSE '{\"title\":\"manual\"}'::jsonb END "
                + "WHERE id IN (:manual,:extracted,:second)")
                .param("manual", manualJob).param("extracted", extractedJob).param("second", secondManualJob).update();

        flyway.target(org.flywaydb.core.api.MigrationVersion.LATEST).load().migrate();

        String manualOrigins = jdbc.sql("SELECT field_origins::text AS o FROM upgrade_v11.job WHERE id=:id")
                .param("id", manualJob).query(String.class).single();
        assertThat(manualOrigins).contains("\"languageRequirements\": \"manual\"", "\"workRightsRestrictions\": \"manual\"",
                "\"graduationConditions\": \"manual\"", "\"experienceCaps\": \"manual\"", "\"requirements\": \"manual\"",
                "\"title\": \"manual\"");
        String extractedOrigins = jdbc.sql("SELECT field_origins::text AS o FROM upgrade_v11.job WHERE id=:id")
                .param("id", extractedJob).query(String.class).single();
        assertThat(extractedOrigins).doesNotContain("languageRequirements", "workRightsRestrictions",
                "graduationConditions", "experienceCaps");
        assertThat(extractedOrigins).contains("\"requirements\": \"extracted\"");
        String secondOrigins = jdbc.sql("SELECT field_origins::text AS o FROM upgrade_v11.job WHERE id=:id")
                .param("id", secondManualJob).query(String.class).single();
        assertThat(secondOrigins).contains("\"requirements\": \"manual\"").doesNotContain("languageRequirements");
    }

    private void insertLegacyChild(UUID job, UUID owner, String origin, String family) {
        if ("languageRequirements".equals(family)) {
            jdbc.sql("INSERT INTO upgrade_v11.job_language_requirement (user_id,job_id,id,position,language,level,origin) "
                    + "VALUES (:u,:j,:id,0,'english','fluent',:o)").param("u", owner).param("j", job)
                    .param("id", UUID.randomUUID()).param("o", origin).update();
        } else if ("workRightsRestrictions".equals(family)) {
            jdbc.sql("INSERT INTO upgrade_v11.job_work_rights_restriction (user_id,job_id,id,position,kind,origin) "
                    + "VALUES (:u,:j,:id,0,'permanent_residency',:o)").param("u", owner).param("j", job)
                    .param("id", UUID.randomUUID()).param("o", origin).update();
        } else if ("graduationConditions".equals(family)) {
            jdbc.sql("INSERT INTO upgrade_v11.job_graduation_condition (user_id,job_id,id,position,accepts_expected,window_kind,cohort_year,origin) "
                    + "VALUES (:u,:j,:id,0,false,'cohort',2026,:o)").param("u", owner).param("j", job)
                    .param("id", UUID.randomUUID()).param("o", origin).update();
        } else if ("experienceCaps".equals(family)) {
            jdbc.sql("INSERT INTO upgrade_v11.job_experience_cap (user_id,job_id,id,position,max_months,scope,origin) "
                    + "VALUES (:u,:j,:id,0,24,'total_full_time',:o)").param("u", owner).param("j", job)
                    .param("id", UUID.randomUUID()).param("o", origin).update();
        } else {
            jdbc.sql("INSERT INTO upgrade_v11.job_requirement (user_id,job_id,id,position,text,priority,origin) "
                    + "VALUES (:u,:j,:id,0,'Keep me','must_have',:o)").param("u", owner).param("j", job)
                    .param("id", UUID.randomUUID()).param("o", origin).update();
        }
    }

    @Test
    void legacyEditedBlanksAreMarkedAmbiguousButUneditedOnesAreNot() throws Exception {
        UUID untouched = UUID.randomUUID();
        UUID edited = UUID.randomUUID();
        UUID owner = UUID.fromString("00000000-0000-4000-8000-000000000001");
        jdbc.sql("""
                INSERT INTO job (user_id,id,raw_text,status,title,district,field_origins,created_at,updated_at)
                VALUES (:u,:id,'Untouched Job','manual','Untouched Job',NULL,'{"title":"manual"}'::jsonb,
                        '2026-01-01T00:00:00Z','2026-01-01T00:00:00Z')
                """).param("u", owner).param("id", untouched).update();
        jdbc.sql("""
                INSERT INTO job (user_id,id,raw_text,status,title,district,field_origins,legacy_ambiguous_fields,created_at,updated_at)
                VALUES (:u,:id,'Edited Job','manual','Edited Job',NULL,'{"title":"manual"}'::jsonb,
                        '["district"]'::jsonb,'2026-01-01T00:00:00Z','2026-01-02T00:00:00Z')
                """).param("u", owner).param("id", edited).update();

        JsonNode untouchedView = json.readTree(client().get().uri("/api/v1/jobs/" + untouched)
                .retrieve().toEntity(String.class).getBody());
        JsonNode editedView = json.readTree(client().get().uri("/api/v1/jobs/" + edited)
                .retrieve().toEntity(String.class).getBody());
        assertThat(untouchedView.get("legacyAmbiguousFields")).isEmpty();
        assertThat(editedView.get("legacyAmbiguousFields")).isNotEmpty();
        assertThat(editedView.get("legacyAmbiguousFields").toString()).contains("district");
        assertThat(editedView.get("legacyAmbiguousFields").toString()).doesNotContain("title");
    }
}
