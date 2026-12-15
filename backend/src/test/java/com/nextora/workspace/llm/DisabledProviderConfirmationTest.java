package com.nextora.workspace.llm;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class DisabledProviderConfirmationTest {

    @org.junit.jupiter.api.io.TempDir
    static java.nio.file.Path storage;

    @org.springframework.test.context.DynamicPropertySource
    static void storagePaths(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> storage.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> storage.resolve("scratch").toString());
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void disabledModelCannotIssueProviderConfirmation() throws Exception {
        var session = RestClient.builder().baseUrl("http://localhost:" + port).build()
                .get()
                .uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser")
                .retrieve()
                .toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();

        assertThatThrownBy(() -> RestClient.builder().baseUrl("http://localhost:" + port).build()
                        .post()
                        .uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie)
                        .header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"purpose\":\"suggest_evidence\",\"resourceId\":\""
                                + UUID.randomUUID() + "\",\"actionId\":\"" + UUID.randomUUID()
                                + "\",\"intent\":{\"provider\":\"Anthropic\",\"model\":\"claude-opus-5-5\","
                                + "\"disclosureVersion\":1,\"categories\":[\"extracted_cv_text\"]}}")
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(error -> {
                    var response = (RestClientResponseException) error;
                    assertThat(response.getStatusCode().value()).isEqualTo(503);
                    assertThat(response.getResponseBodyAsString()).contains("\"code\":\"MODEL_UNAVAILABLE\"");
                });
    }
}
