package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY=",
        "nextora.static-index=classpath:/test-shell/index.html"
})
class SpaShellTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void shellServedForClientRoutes() {
        for (String route : new String[]{"/", "/jobs/1", "/applications", "/evidence", "/cvs", "/profile", "/settings"}) {
            var response = client().get().uri(route).retrieve().toEntity(String.class);
            assertThat(response.getStatusCode().value()).as(route).isEqualTo(200);
            assertThat(response.getHeaders().getContentType())
                    .as(route)
                    .isEqualTo(MediaType.TEXT_HTML);
            assertThat(response.getBody()).as(route).contains("shell-probe");
        }
        var asset = client().get().uri("/assets/probe.js").retrieve().toBodilessEntity();
        assertThat(asset.getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void unknownPageGetsShellWithNotFoundStatus() {
        for (String route : new String[]{"/nope", "/nope/deeper/still"}) {
            assertThatThrownBy(() -> client().get()
                            .uri(route)
                            .accept(MediaType.TEXT_HTML)
                            .retrieve()
                            .toEntity(String.class))
                    .as(route)
                    .isInstanceOf(RestClientResponseException.class)
                    .satisfies(ex -> {
                        var response = (RestClientResponseException) ex;
                        assertThat(response.getStatusCode().value()).isEqualTo(404);
                        assertThat(response.getResponseBodyAsString()).contains("shell-probe");
                    });
        }
    }

    @Test
    void nonPageRequestsStayPlain404() {
        record Probe(String uri, MediaType accept) {}
        for (var probe : new Probe[]{
                new Probe("/assets/missing.js", MediaType.TEXT_HTML),
                new Probe("/favicon.ico", MediaType.parseMediaType("image/*")),
                new Probe("/nope", MediaType.APPLICATION_JSON),
                new Probe("/logo.png", MediaType.TEXT_HTML)}) {
            assertThatThrownBy(() -> client().get()
                            .uri(probe.uri())
                            .accept(probe.accept())
                            .retrieve()
                            .toEntity(String.class))
                    .as(probe.uri())
                    .isInstanceOf(RestClientResponseException.class)
                    .satisfies(ex -> {
                        var response = (RestClientResponseException) ex;
                        assertThat(response.getStatusCode().value()).isEqualTo(404);
                        assertThat(response.getResponseBodyAsString()).doesNotContain("shell-probe");
                    });
        }
    }

    @Test
    void apiRoutesStayProblems() {
        var workspace = client().get().uri("/api/v1/workspace").retrieve().toEntity(String.class);
        assertThat(workspace.getStatusCode().value()).isEqualTo(200);
        assertThat(workspace.getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);

        assertThatThrownBy(() -> client().get()
                        .uri("/api/v1/missing")
                        .accept(MediaType.APPLICATION_PROBLEM_JSON)
                        .retrieve()
                        .toBodilessEntity())
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> {
                    var problem = (RestClientResponseException) ex;
                    assertThat(problem.getStatusCode().value()).isEqualTo(404);
                    assertThat(problem.getResponseBodyAsString()).contains("\"code\":\"NOT_FOUND\"");
                });
    }
}
