package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(ProfileIsolationTest.SecondUserConfig.class)
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class ProfileIsolationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    private static final UUID DEFAULT_USER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SECOND_USER = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void secondCandidateProfileIsIsolated() throws Exception {
        assertThat(currentUser.userId()).isEqualTo(SECOND_USER);
        jdbc.sql(
                        """
                        INSERT INTO candidate_profile (user_id, work_permission, full_time_experience_months)
                        VALUES (:u, 'no', 24)
                        ON CONFLICT (user_id) DO UPDATE SET work_permission = EXCLUDED.work_permission
                        """)
                .param("u", DEFAULT_USER)
                .update();

        String json = client().get().uri("/api/v1/profile").retrieve().toEntity(String.class).getBody();
        JsonNode profile = objectMapper.readTree(json);
        assertThat(profile.get("workPermission").isNull()).isTrue();
        assertThat(profile.get("fullTimeExperienceMonths").isNull()).isTrue();

        client().patch()
                .uri("/api/v1/profile")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"workPermission\":\"yes\"}")
                .retrieve()
                .toBodilessEntity();
        client().post()
                .uri("/api/v1/profile/work-rights-statement")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"statementId\":\"hk_permanent_resident\"}")
                .retrieve()
                .toBodilessEntity();

        String wp = jdbc.sql("SELECT work_permission FROM candidate_profile WHERE user_id = :u")
                .param("u", DEFAULT_USER)
                .query(String.class)
                .single();
        assertThat(wp).isEqualTo("no");
        Boolean pr = jdbc.sql("SELECT hong_kong_permanent_resident FROM candidate_profile WHERE user_id = :u")
                .param("u", DEFAULT_USER)
                .query(Boolean.class)
                .optional()
                .orElse(null);
        assertThat(pr).isNull();
        Long ownRows = jdbc.sql("SELECT COUNT(*) FROM candidate_profile WHERE user_id = :u")
                .param("u", SECOND_USER)
                .query(Long.class)
                .single();
        assertThat(ownRows).isEqualTo(1L);

        JsonNode own = objectMapper.readTree(
                client().get().uri("/api/v1/profile").retrieve().toEntity(String.class).getBody());
        assertThat(own.get("hongKongPermanentResident").asBoolean()).isTrue();
        assertThat(own.get("workPermission").asString()).isEqualTo("yes");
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
