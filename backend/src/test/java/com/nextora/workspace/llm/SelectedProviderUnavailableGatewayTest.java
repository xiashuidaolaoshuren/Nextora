package com.nextora.workspace.llm;

import com.nextora.workspace.common.api.RequestFailure;
import com.nextora.workspace.common.approval.ProviderDisclosure;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(SelectedProviderUnavailableGatewayTest.Probe.class)
@TestPropertySource(properties = {
        "NEXTORA_LLM_PROVIDER=deepseek",
        "DEEPSEEK_API_KEY=",
        "DEEPSEEK_MODEL=deepseek-flash",
        "ANTHROPIC_API_KEY=anthropic-key",
        "ANTHROPIC_MODEL=claude-opus-5-5"
})
class SelectedProviderUnavailableGatewayTest {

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
    LlmGateway gateway;

    @Autowired
    ProviderDisclosure disclosure;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    Probe.Constructions constructions;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void workspaceReportsNoModelWhenSelectedKeyIsBlankDespiteInactiveProviderKey() {
        assertThat(disclosure.provider()).isEqualTo("DeepSeek");
        assertThat(disclosure.model()).isEqualTo("deepseek-flash");
        assertThat(disclosure.available()).isFalse();
        ResponseEntity<String> response = client().get().uri("/api/v1/workspace").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"available\":false");
        assertThat(response.getBody()).doesNotContain("\"provider\"");
        assertThat(response.getBody()).doesNotContain("deepseek-key").doesNotContain("anthropic-key");
    }

    @Test
    void grantAndTaskAreRefusedWithoutAdmittingOrConstructingProvider() throws Exception {
        var session = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String cookie = session.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
        String csrf = objectMapper.readTree(session.getBody()).get("csrfToken").asString();
        UUID resourceId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        int constructionsBefore = constructions.value.get();

        assertThatThrownBy(() -> client().post().uri("/api/v1/confirmations")
                        .header(HttpHeaders.COOKIE, cookie)
                        .header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"purpose\":\"extract_job\",\"resourceId\":\"" + resourceId
                                + "\",\"actionId\":\"" + actionId
                                + "\",\"intent\":{\"provider\":\"DeepSeek\",\"model\":\"deepseek-flash\","
                                + "\"disclosureVersion\":1,\"categories\":[\"sanitized_job_text\"]}}")
                        .retrieve().body(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(error -> {
                    RestClientResponseException failure = (RestClientResponseException) error;
                    assertThat(failure.getStatusCode().value()).isEqualTo(503);
                    assertThat(failure.getResponseBodyAsString()).contains("MODEL_UNAVAILABLE")
                            .doesNotContain("deepseek-key").doesNotContain("anthropic-key");
                });

        var admissions = new AtomicInteger();
        assertThatThrownBy(() -> gateway.extractJob(
                        new TaskAction(resourceId, actionId, "unused-token", "unused-session"),
                        () -> {
                            admissions.incrementAndGet();
                            return new TaskAdmission<>(new ExtractionSource("sanitized posting"), 0, () -> true);
                        },
                        draft -> true))
                .isInstanceOf(RequestFailure.class)
                .satisfies(error -> {
                    RequestFailure failure = (RequestFailure) error;
                    assertThat(failure.status().value()).isEqualTo(503);
                    assertThat(failure.code()).isEqualTo("MODEL_UNAVAILABLE");
                    assertThat(failure.getMessage()).doesNotContain("deepseek-key").doesNotContain("anthropic-key");
                });
        assertThat(admissions).hasValue(0);
        assertThat(constructions.value).hasValue(constructionsBefore);
    }

    @TestConfiguration
    static class Probe {
        static final class Constructions {
            final AtomicInteger value = new AtomicInteger();
        }

        @Bean
        Constructions constructions() {
            return new Constructions();
        }

        @Bean
        static BeanPostProcessor constructionProbe(Constructions constructions) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof TaskProvider) {
                        constructions.value.incrementAndGet();
                    }
                    return bean;
                }
            };
        }
    }
}
