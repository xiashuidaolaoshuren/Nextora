package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(JobIntakeIsolationTest.SecondUserConfig.class)
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class JobIntakeIsolationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    JdbcClient jdbc;

    private static final UUID DEFAULT_USER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SECOND_USER = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test
    void secondCandidateCannotAccessFirstCandidatesJob() {
        assertThat(currentUser.userId()).isEqualTo(SECOND_USER);
        UUID jobId = UUID.randomUUID();
        jdbc.sql(
                        """
                                INSERT INTO job (user_id, id, status, requirements_revision, field_origins)
                                VALUES (:u, :id, 'manual', 1, '{}'::jsonb)
                                """)
                .param("u", DEFAULT_USER)
                .param("id", jobId)
                .update();

        RestClient client = RestClient.builder().baseUrl("http://localhost:" + port).build();
        assertThatThrownBy(() -> client.get().uri("/api/v1/jobs/" + jobId).retrieve().toBodilessEntity())
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(
                        ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(404));

        assertThatThrownBy(() -> client.get().uri("/api/v1/jobs/" + jobId + "/match").retrieve().toBodilessEntity())
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(
                        ex -> {
                            var r = (RestClientResponseException) ex;
                            assertThat(r.getStatusCode().value()).isEqualTo(404);
                            assertThat(r.getResponseBodyAsString()).contains("NOT_FOUND");
                        });

        String list = client.get().uri("/api/v1/jobs").retrieve().toEntity(String.class).getBody();
        assertThat(list).doesNotContain(jobId.toString());

        String dup = client.post()
                .uri("/api/v1/jobs/duplicate-check")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"rawText\":\"Seed text for dup\"}")
                .retrieve()
                .toEntity(String.class)
                .getBody();
        assertThat(dup).doesNotContain(jobId.toString());
    }

    @TestConfiguration
    static class SecondUserConfig {
        @Bean
        SecondUserFixture secondUserFixture(JdbcClient jdbc) {
            jdbc.sql("INSERT INTO candidate (id) VALUES (:id) ON CONFLICT DO NOTHING")
                    .param("id", SECOND_USER)
                    .update();
            jdbc.sql(
                            """
                                    INSERT INTO workspace_state (user_id, epoch) VALUES (:id, 42)
                                    ON CONFLICT (user_id) DO UPDATE SET epoch = EXCLUDED.epoch
                                    """)
                    .param("id", SECOND_USER)
                    .update();
            return new SecondUserFixture();
        }

        @Bean
        @Primary
        CurrentUser secondCandidate(SecondUserFixture ignored) {
            return () -> SECOND_USER;
        }

        record SecondUserFixture() {}
    }
}
