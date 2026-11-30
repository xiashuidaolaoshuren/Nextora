package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class WorkspaceFoundationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    OwnerWorkGate ownerWorkGate;

    @Autowired
    JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void workspaceStatusWithoutKey() {
        var response = client().get().uri("/api/v1/workspace").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        String body = response.getBody();
        assertThat(body).contains("\"storage\":\"local\"");
        assertThat(body).contains("\"disclosureVersion\":1");
        assertThat(body).contains("\"available\":false");
        assertThat(body).doesNotContain("\"provider\"");
        assertThat(body).doesNotContainIgnoringCase("anthropic");
    }

    @Test
    void unknownApiRouteProblem() {
        try {
            client().get()
                    .uri("/api/v1/missing-route")
                    .accept(MediaType.APPLICATION_PROBLEM_JSON)
                    .retrieve()
                    .toEntity(String.class);
            throw new AssertionError("expected 404");
        } catch (RestClientResponseException ex) {
            assertThat(ex.getStatusCode().value()).isEqualTo(404);
            assertThat(ex.getResponseBodyAsString()).contains("\"code\":\"NOT_FOUND\"");
            assertThat(ex.getResponseBodyAsString()).doesNotContain("\"detail\"");
        }
    }

    @Test
    void openApiDocumentMatchesSource() throws Exception {
        Path source = Path.of("..", "api", "openapi.yaml").toAbsolutePath().normalize();
        String expected = Files.readString(source);
        var response = client().get().uri("/api/v1/openapi.yaml").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isEqualTo(expected);
    }

    @Test
    void localUserSurvivesRestart() {
        UUID id = currentUser.userId();
        long count = jdbc.sql("SELECT COUNT(*) FROM candidate").query(Long.class).single();
        assertThat(count).isEqualTo(1);
        assertThat(jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id = :id")
                .param("id", id)
                .query(Long.class)
                .single()).isEqualTo(1L);
    }

    @Test
    void ownerWorkGateRollsBackAndReadsEpoch() {
        long before = ownerWorkGate.currentEpoch();
        UUID id = currentUser.userId();
        assertThatThrownBy(() -> ownerWorkGate.inOwnerTransaction(() -> {
            jdbc.sql("UPDATE workspace_state SET epoch = epoch + 1 WHERE user_id = :id")
                    .param("id", id)
                    .update();
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(ownerWorkGate.currentEpoch()).isEqualTo(before);
        ownerWorkGate.inOwnerTransaction(() -> {
            jdbc.sql("UPDATE workspace_state SET epoch = epoch + 1 WHERE user_id = :id")
                    .param("id", id)
                    .update();
            return null;
        });
        assertThat(ownerWorkGate.currentEpoch()).isEqualTo(before + 1);
        jdbc.sql("UPDATE workspace_state SET epoch = :e WHERE user_id = :id")
                .param("e", before)
                .param("id", id)
                .update();
    }

    @Test
    void spaFallbackLeavesApiUntouched() {
        assertThatThrownBy(() -> client().get().uri("/").retrieve().toBodilessEntity())
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> client().get()
                        .uri("/api/v1/missing")
                        .accept(MediaType.APPLICATION_PROBLEM_JSON)
                        .retrieve()
                        .toBodilessEntity())
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(404));
    }

}
