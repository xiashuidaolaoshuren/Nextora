package com.nextora.workspace.llm;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(JobExtractionApiTest.FakeProvider.class)
@TestPropertySource(properties = {"ANTHROPIC_API_KEY=test-key", "ANTHROPIC_MODEL=claude-opus-5-5"})
class JobExtractionApiTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired FakeState fake;

    private static final String RAW = "Title: Engineer\nHiring Company: Acme Ltd\nLocation: Central\n"
            + "Fluent English required.\nNo more than 2 years of full-time work experience.\nBuild reliable systems.";

    private static final String REPLY = """
            {"title":{"value":"Engineer","quote":"Title: Engineer"},
             "hiringCompany":{"value":"Acme Ltd","quote":"Hiring Company: Acme Ltd"},
             "posterName":null,"posterType":null,"district":{"value":"Central","quote":"Location: Central"},
             "workMode":null,"salaryMinHkdMonthly":null,"salaryMaxHkdMonthly":null,"deadline":null,
             "employmentType":null,"experienceLevel":null,
             "conditions":[{"kind":"language","text":"Fluent English","quote":"Fluent English required."},
                           {"kind":"experience_cap","text":"No more than 2 years","quote":"No more than 2 years of full-time work experience."}],
             "requirements":[{"priority":"must_have","text":"Build reliable systems","quote":"Build reliable systems."}]}
            """;

    @Test
    void explicitGrantSendsOnlyStoredTextPublishesSpansAndReplaysWithoutASecondCall() throws Exception {
        fake.reply.set(REPLY);
        String cookie = interaction();
        String created = client().post().uri("/api/v1/jobs").header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON).body("{\"rawText\":" + json.writeValueAsString(RAW) + "}")
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(json.readTree(created).get("job").get("id").asString());
        String sanitized = json.readTree(created).get("job").get("sanitizedText").asString();
        UUID action = UUID.randomUUID();
        String token = token(cookie, jobId, action);
        int before = fake.calls.get();

        JsonNode result = extract(cookie, jobId, action, token);
        assertThat(result.get("disposition").asString()).isEqualTo("completed");
        assertThat(result.get("replayed").asBoolean()).isFalse();
        assertThat(fake.calls).hasValue(before + 1);
        assertThat(fake.input.get()).isEqualTo(sanitized);
        JsonNode job = result.get("job");
        assertThat(job.get("title").asString()).isEqualTo("Engineer");
        assertThat(job.get("posterName").isNull()).isTrue();
        assertThat(job.get("rawText").asString()).isEqualTo(RAW);
        assertThat(job.get("languageRequirements")).hasSize(1);
        assertThat(job.get("experienceCaps")).hasSize(1);
        String quote = "Fluent English required.";
        var accepted = findReview(job, "languageRequirements", "accepted");
        int start = accepted.get("span").get("start").asInt();
        int end = accepted.get("span").get("end").asInt();
        assertThat(RAW.substring(start, end)).isEqualTo(quote);

        JsonNode replay = extract(cookie, jobId, action, token);
        assertThat(replay.get("replayed").asBoolean()).isTrue();
        assertThat(fake.calls).hasValue(before + 1);
    }

    @Test
    void inFlightCandidateEditWinsAndUnverifiedSuggestionStaysReviewOnly() throws Exception {
        fake.reply.set(REPLY.replace("\"quote\":\"Title: Engineer\"", "\"quote\":\"Title: Enginear\""));
        String cookie = interaction();
        String created = client().post().uri("/api/v1/jobs").header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON).body("{\"rawText\":" + json.writeValueAsString(RAW) + "}")
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(json.readTree(created).get("job").get("id").asString());
        UUID action = UUID.randomUUID();
        String token = token(cookie, jobId, action);
        fake.hook.set(() -> {
            int status = client().patch().uri("/api/v1/jobs/" + jobId).header(HttpHeaders.COOKIE, cookie)
                    .contentType(MediaType.APPLICATION_JSON).body("{\"fields\":{\"title\":\"Candidate Title\"}}")
                    .exchange((request, response) -> response.getStatusCode().value());
            assertThat(status).isEqualTo(200);
        });
        try {
            JsonNode result = extract(cookie, jobId, action, token);
            JsonNode job = result.get("job");
            assertThat(job.get("title").asString()).isEqualTo("Candidate Title");
            assertThat(job.get("fieldOrigins").get("title").asString()).isEqualTo("manual");
            assertThat(job.get("district").asString()).isEqualTo("Central");
            JsonNode weak = findReview(job, "title", "needs_review");
            assertThat(weak.get("quoteStatus").asString()).isEqualTo("unverified");
            assertThat(weak.hasNonNull("span")).isFalse();
            assertThat(job.get("status").asString()).isEqualTo("needs_review");
        } finally {
            fake.hook.set(null);
        }
    }

    @Test
    void extractionPreservesRequirementsAndConditionsSuppliedAtCreation() throws Exception {
        fake.reply.set(REPLY);
        String cookie = interaction();
        String body = """
                {"rawText":%s,"requirements":[{"text":"Keep manual duty","priority":"must_have"}],
                 "languageRequirements":[{"language":"mandarin","level":"basic"}],
                 "workRightsRestrictions":[{"kind":"permanent_residency","timing":"current"}],
                 "graduationConditions":[{"acceptsExpected":true,"windowKind":"cohort","cohortYear":2026,"degreeLevel":"bachelor"}],
                 "experienceCaps":[{"maxMonths":12,"scope":"total_full_time"}]}
                """.formatted(json.writeValueAsString(RAW));
        String created = client().post().uri("/api/v1/jobs").header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().toEntity(String.class).getBody();
        JsonNode before = json.readTree(created).get("job");
        UUID jobId = UUID.fromString(before.get("id").asString());
        UUID action = UUID.randomUUID();
        String token = token(cookie, jobId, action);

        JsonNode result = extract(cookie, jobId, action, token);
        JsonNode job = result.get("job");
        assertThat(result.get("disposition").asString()).isEqualTo("completed");
        assertThat(job.get("requirementsRevision").asLong()).isEqualTo(before.get("requirementsRevision").asLong());
        assertThat(job.get("requirements").get(0).get("id").asString())
                .isEqualTo(before.get("requirements").get(0).get("id").asString());
        assertThat(job.get("requirements").get(0).get("text").asString()).isEqualTo("Keep manual duty");
        assertThat(job.get("languageRequirements").get(0).get("id").asString())
                .isEqualTo(before.get("languageRequirements").get(0).get("id").asString());
        assertThat(job.get("workRightsRestrictions").get(0).get("kind").asString()).isEqualTo("permanent_residency");
        assertThat(job.get("graduationConditions").get(0).get("cohortYear").asInt()).isEqualTo(2026);
        assertThat(job.get("experienceCaps").get(0).get("maxMonths").asInt()).isEqualTo(12);
        for (String key : java.util.List.of("requirements", "languageRequirements", "workRightsRestrictions",
                "graduationConditions", "experienceCaps")) {
            assertThat(job.get("fieldOrigins").get(key).asString()).as(key).isEqualTo("manual");
        }
    }

    @Test
    void invalidRequestShapeAndUnavailableTextMakeNoProviderCall() throws Exception {
        String cookie = interaction();
        String created = client().post().uri("/api/v1/jobs").header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON).body("{\"rawText\":" + json.writeValueAsString(RAW) + "}")
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(json.readTree(created).get("job").get("id").asString());
        int before = fake.calls.get();
        try {
            client().post().uri("/api/v1/jobs/" + jobId + "/extraction").header(HttpHeaders.COOKIE, cookie)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"actionId\":\"" + UUID.randomUUID() + "\",\"confirmationToken\":\"x\",\"rawText\":\"injected\"}")
                    .retrieve().toBodilessEntity();
            throw new AssertionError("expected 400");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(400);
        }
        assertThat(fake.calls).hasValue(before);
    }

    @Test
    void oneQuoteNamingSeveralLanguagesBecomesOneConditionEachPlusASuggestionForTheRest() throws Exception {
        String quote = "Fluent in Cantonese and English; good command of written Chinese";
        fake.reply.set("""
                {"title":null,"hiringCompany":null,"posterName":null,"posterType":null,"district":null,
                 "workMode":null,"salaryMinHkdMonthly":null,"salaryMaxHkdMonthly":null,"deadline":null,
                 "employmentType":null,"experienceLevel":null,
                 "conditions":[{"kind":"language","text":"Fluent Cantonese","quote":"%1$s"},
                               {"kind":"language","text":"Fluent English","quote":"%1$s"}],
                 "requirements":[]}
                """.formatted(quote));
        String cookie = interaction();
        String created = client().post().uri("/api/v1/jobs").header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON).body("{\"rawText\":" + json.writeValueAsString(quote) + "}")
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(json.readTree(created).get("job").get("id").asString());
        UUID action = UUID.randomUUID();

        JsonNode job = extract(cookie, jobId, action, token(cookie, jobId, action)).get("job");

        assertThat(job.get("languageRequirements")).hasSize(2);
        assertThat(job.get("languageRequirements").findValuesAsString("language"))
                .containsExactlyInAnyOrder("cantonese", "english");
        assertThat(java.util.stream.StreamSupport.stream(job.get("reviews").spliterator(), false)
                .filter(review -> "needs_review".equals(review.get("reviewState").asString())
                        && "languageRequirements".equals(review.get("field").asString())))
                .hasSize(1);
        JsonNode match = json.readTree(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .header(HttpHeaders.COOKIE, cookie).retrieve().body(String.class));
        assertThat(java.util.stream.StreamSupport.stream(match.get("eligibility").spliterator(), false)
                .filter(row -> "language".equals(row.get("dimension").asString()))
                .map(row -> row.get("reasonCode").asString()))
                .containsExactlyInAnyOrder("PROFILE_FACT_MISSING", "PROFILE_FACT_MISSING",
                        "INCOMPARABLE_LANGUAGE_MODALITY");
    }

    private JsonNode findReview(JsonNode job, String field, String state) {
        for (JsonNode review : job.get("reviews")) {
            if (field.equals(review.get("field").asString()) && state.equals(review.get("reviewState").asString())) {
                return review;
            }
        }
        throw new AssertionError("missing review " + field + "/" + state);
    }

    private JsonNode extract(String cookie, UUID job, UUID action, String token) throws Exception {
        String body = client().post().uri("/api/v1/jobs/{id}/extraction", job).header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"actionId\":\"" + action + "\",\"confirmationToken\":\"" + token + "\"}")
                .retrieve().toEntity(String.class).getBody();
        return json.readTree(body);
    }

    private String interaction() {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        return response.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
    }

    private String token(String cookie, UUID job, UUID action) throws Exception {
        var session = client().get().uri("/api/v1/confirmations/session").header(HttpHeaders.COOKIE, cookie)
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        String csrf = json.readTree(session.getBody()).get("csrfToken").asString();
        String body = client().post().uri("/api/v1/confirmations").header(HttpHeaders.COOKIE, cookie)
                .header("X-CSRF-Token", csrf).contentType(MediaType.APPLICATION_JSON)
                .body("{\"purpose\":\"extract_job\",\"resourceId\":\"" + job + "\",\"actionId\":\"" + action
                        + "\",\"intent\":{\"provider\":\"Anthropic\",\"model\":\"claude-opus-5-5\","
                        + "\"disclosureVersion\":1,\"categories\":[\"sanitized_job_text\"]}}")
                .retrieve().toEntity(String.class).getBody();
        return json.readTree(body).get("confirmationToken").asString();
    }

    private RestClient client() { return RestClient.builder().baseUrl("http://localhost:" + port).build(); }

    static class FakeState {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<String> input = new AtomicReference<>();
        final AtomicReference<String> reply = new AtomicReference<>(REPLY);
        final AtomicReference<Runnable> hook = new AtomicReference<>();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeProvider {
        @Bean FakeState fakeState() { return new FakeState(); }

        @Bean @Primary
        TaskProvider provider(FakeState fake) {
            return (purpose, text, timeout) -> {
                fake.calls.incrementAndGet();
                fake.input.set(text);
                Runnable action = fake.hook.get();
                if (action != null) action.run();
                return new TaskProvider.ProviderReply(fake.reply.get(), 11, 7);
            };
        }
    }
}
