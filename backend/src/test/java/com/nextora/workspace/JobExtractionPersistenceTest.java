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
