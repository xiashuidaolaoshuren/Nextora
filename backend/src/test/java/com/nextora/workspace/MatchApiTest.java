package com.nextora.workspace;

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
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@Import(MatchApiTest.ClockConfig.class)
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class MatchApiTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    MutableClock mutableClock;

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void rawOnlyJobReturnsFourMissingConditionUnknownRows() throws Exception {
        String created = client().post()
                .uri("/api/v1/jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"rawText\":\"HK permanent resident required. Fluent English.\"}")
                .retrieve()
                .toEntity(String.class)
                .getBody();
        UUID jobId = UUID.fromString(objectMapper.readTree(created).get("job").get("id").asString());

        var response = client().get()
                .uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve()
                .toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");

        JsonNode match = objectMapper.readTree(response.getBody());
        assertThat(match.get("jobId").asString()).isEqualTo(jobId.toString());
        assertThat(match.get("rulesVersion").asString()).isEqualTo("v4");
        assertThat(match.hasNonNull("assessedAt")).isTrue();
        assertThat(match.hasNonNull("assessmentDate")).isTrue();

        JsonNode eligibility = match.get("eligibility");
        assertThat(eligibility).hasSize(4);
        List<String> dimensions = List.of(
                eligibility.get(0).get("dimension").asString(),
                eligibility.get(1).get("dimension").asString(),
                eligibility.get(2).get("dimension").asString(),
                eligibility.get(3).get("dimension").asString());
        assertThat(dimensions).containsExactlyInAnyOrder("work_rights", "language", "graduation", "experience_cap");
        for (JsonNode row : eligibility) {
            assertThat(row.get("status").asString()).isEqualTo("unknown");
            assertThat(row.get("reasonCode").asString()).isEqualTo("JOB_CONDITION_NOT_STATED");
        }
    }

    @Test
    void combinedFutureSponsorshipProhibitionNeverPassesFromStartFactOrOldStartProjection() throws Exception {
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"sponsorshipToStart\":false}")
                .retrieve().toBodilessEntity();
        String quote = "We do not sponsor work visas at present or in the future.";
        UUID job = insertExtractedWorkRights(quote, "sponsorship_to_start");
        JsonNode match = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + job + "/match")
                .retrieve().toEntity(String.class).getBody());
        JsonNode row = match.get("eligibility").get(0);
        assertThat(row.get("status").asString()).isEqualTo("unknown");
        assertThat(row.get("reasonCode").asString()).isEqualTo("QUOTE_MISMATCHES_CONDITION");
    }

    @Test
    void negatedPermissionAndClippedPermissionNeverConflictWithNoWorkPermission() throws Exception {
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"workPermission\":\"no\"}")
                .retrieve().toBodilessEntity();
        UUID negated = insertExtractedWorkRights(
                "Applicants without the right to work in Hong Kong may also apply.", "work_permission");
        UUID clipped = insertExtractedWorkRights("right to work in Hong Kong", "work_permission");
        for (UUID job : List.of(negated, clipped)) {
            JsonNode match = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + job + "/match")
                    .retrieve().toEntity(String.class).getBody());
            JsonNode row = match.get("eligibility").get(0);
            assertThat(row.get("status").asString()).isEqualTo("unknown");
            assertThat(row.get("reasonCode").asString()).isEqualTo("QUOTE_MISMATCHES_CONDITION");
        }
    }

    private UUID insertExtractedWorkRights(String quote, String kind) {
        UUID owner = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID job = UUID.randomUUID();
        jdbc.sql("INSERT INTO job (user_id,id,status,raw_text,sanitized_text,field_origins) VALUES (:u,:id,'needs_review',:q,:q,'{}'::jsonb)")
                .param("u", owner).param("id", job).param("q", quote).update();
        jdbc.sql("INSERT INTO job_work_rights_restriction (user_id,job_id,id,position,kind,quoted_sentence,origin) VALUES (:u,:j,:id,0,:k,:q,'extracted')")
                .param("u", owner).param("j", job).param("id", UUID.randomUUID()).param("k", kind).param("q", quote).update();
        return job;
    }

    @Test
    void hkMidnightMovesFallbackResultWithoutMovingExplicitDate() throws Exception {
        // Set profile graduation to 2025-12-01
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"graduationDates\":[{\"degreeLevel\":\"bachelor\",\"status\":\"completed\",\"year\":2025,\"month\":12,\"day\":1}]}")
                .retrieve().toBodilessEntity();

        // Job A: relative 12 months with no referenceDate/referenceEvent (uses HK assessmentDate fallback)
        String jobABody = """
                {"fields":{"title":"Fallback Job"},"graduationConditions":[{"acceptsExpected":false,"windowKind":"relative","relativeMonths":12}]}
                """;
        UUID jobA = UUID.fromString(objectMapper.readTree(
                client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(jobABody).retrieve().toEntity(String.class).getBody())
                .get("job").get("id").asString());

        // Job B: relative 12 months with fixed explicit referenceDate 2026-12-01
        String jobBBody = """
                {"fields":{"title":"Fixed Date Job"},"graduationConditions":[{"acceptsExpected":false,"windowKind":"relative","relativeMonths":12,"referenceDate":"2026-12-01"}]}
                """;
        UUID jobB = UUID.fromString(objectMapper.readTree(
                client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(jobBBody).retrieve().toEntity(String.class).getBody())
                .get("job").get("id").asString());

        // Before HK midnight: 2026-12-01T15:59:59Z = 2026-12-01 23:59:59 HKT
        mutableClock.set(Instant.parse("2026-12-01T15:59:59Z"));
        JsonNode matchABefore = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobA + "/match").retrieve().toEntity(String.class).getBody());
        JsonNode matchBBefore = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobB + "/match").retrieve().toEntity(String.class).getBody());

        assertThat(matchABefore.get("assessmentDate").asString()).isEqualTo("2026-12-01");
        JsonNode gradABefore = findEligibility(matchABefore, "graduation");
        assertThat(gradABefore.get("status").asString()).isEqualTo("pass");
        assertThat(gradABefore.get("basis").asString()).isEqualTo("assessment_date");
        assertThat(findEligibility(matchBBefore, "graduation").get("status").asString()).isEqualTo("pass");

        // After HK midnight: 2026-12-01T16:00:00Z = 2026-12-02 00:00:00 HKT (no writes)
        mutableClock.set(Instant.parse("2026-12-01T16:00:00Z"));
        JsonNode matchAAfter = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobA + "/match").retrieve().toEntity(String.class).getBody());
        JsonNode matchBAfter = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobB + "/match").retrieve().toEntity(String.class).getBody());

        assertThat(matchAAfter.get("assessmentDate").asString()).isEqualTo("2026-12-02");
        assertThat(findEligibility(matchAAfter, "graduation").get("status").asString()).isEqualTo("fail");
        assertThat(findEligibility(matchBAfter, "graduation").get("status").asString()).isEqualTo("pass");
    }

    @Test
    void listReturnsLiveDetailEquivalentEligibilitySummaries() throws Exception {
        mutableClock.set(Instant.parse("2026-12-01T12:00:00Z"));
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"hongKongPermanentResident\":false,\"languages\":[{\"language\":\"English\",\"level\":\"basic\"}]}")
                .retrieve().toBodilessEntity();

        // Job 1: 1 conflict (permanent_residency), 3 unknown
        String j1 = """
                {"fields":{"title":"List Job 1"},"workRightsRestrictions":[{"kind":"permanent_residency"}]}
                """;
        UUID id1 = UUID.fromString(objectMapper.readTree(
                client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(j1).retrieve().toEntity(String.class).getBody())
                .get("job").get("id").asString());

        var listResp = client().get().uri("/api/v1/jobs").retrieve().toEntity(String.class);
        assertThat(listResp.getHeaders().getCacheControl()).contains("no-store");
        JsonNode list = objectMapper.readTree(listResp.getBody());
        JsonNode entry = null;
        for (JsonNode item : list) {
            if (id1.toString().equals(item.get("id").asString())) {
                entry = item;
                break;
            }
        }
        assertThat(entry).isNotNull();
        assertThat(entry.hasNonNull("eligibilitySummary")).isTrue();
        JsonNode summary = entry.get("eligibilitySummary");
        assertThat(summary.get("conflictCount").asInt()).isEqualTo(1);
        assertThat(summary.get("unknownCount").asInt()).isEqualTo(3);
        assertThat(summary.get("rulesVersion").asString()).isEqualTo("v4");
        assertThat(summary.get("assessmentDate").asString()).isEqualTo("2026-12-01");

        // Edit Profile -> list reflects immediately
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"hongKongPermanentResident\":true}")
                .retrieve().toBodilessEntity();
        JsonNode listAfter = objectMapper.readTree(client().get().uri("/api/v1/jobs").retrieve().toEntity(String.class).getBody());
        JsonNode entryAfter = null;
        for (JsonNode item : listAfter) {
            if (id1.toString().equals(item.get("id").asString())) {
                entryAfter = item;
                break;
            }
        }
        assertThat(entryAfter.get("eligibilitySummary").get("conflictCount").asInt()).isEqualTo(0);
        assertThat(entryAfter.get("eligibilitySummary").get("unknownCount").asInt()).isEqualTo(3);
    }

    @Test
    void missingJobReturns404AndMatchingNeverGatesApplicationsOrAltersNonListSummaries() throws Exception {
        // Missing job -> 404 NOT_FOUND
        UUID missingId = UUID.randomUUID();
        assertThatThrownBy(() -> client().get().uri("/api/v1/jobs/" + missingId + "/match").retrieve().toBodilessEntity())
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> {
                    var r = (RestClientResponseException) ex;
                    assertThat(r.getStatusCode().value()).isEqualTo(404);
                    assertThat(r.getResponseBodyAsString()).contains("NOT_FOUND");
                });

        // Conflicting job (permanent_residency vs false)
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"hongKongPermanentResident\":false,\"visaStatus\":\"IANG\",\"restrictionNotes\":\"secret note\"}")
                .retrieve().toBodilessEntity();

        String body = """
                {"rawText":"Duplicate shape check body","fields":{"title":"Conflicting Job","district":"Central"},"workRightsRestrictions":[{"kind":"permanent_residency"}]}
                """;
        String c1 = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(objectMapper.readTree(c1).get("job").get("id").asString());

        // Second create -> possibleDuplicates uses JobSummary without eligibilitySummary
        String c2 = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toEntity(String.class).getBody();
        JsonNode dupes = objectMapper.readTree(c2).get("possibleDuplicates");
        assertThat(dupes).isNotEmpty();
        assertThat(dupes.get(0).has("eligibilitySummary")).isFalse();

        // Match response never leaks visaStatus or restrictionNotes
        String matchJson = client().get().uri("/api/v1/jobs/" + jobId + "/match").retrieve().toEntity(String.class).getBody();
        assertThat(matchJson).doesNotContain("IANG").doesNotContain("secret note");

        // Creating an application on a conflicting job succeeds
        String appResp = client().post().uri("/api/v1/applications").contentType(MediaType.APPLICATION_JSON)
                .body("{\"jobId\":\"" + jobId + "\"}")
                .retrieve().toEntity(String.class).getBody();
        JsonNode app = objectMapper.readTree(appResp);
        assertThat(app.get("status").asString()).isEqualTo("saved");
        String appDetail = client().get().uri("/api/v1/applications/" + app.get("id").asString()).retrieve().toEntity(String.class).getBody();
        JsonNode detail = objectMapper.readTree(appDetail);
        if (detail.hasNonNull("job")) {
            assertThat(detail.get("job").has("eligibilitySummary")).isFalse();
        }
    }

    @Test
    void eachStatedConditionKeepsItsOwnResult() throws Exception {
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"hongKongPermanentResident":false,"workPermission":null,"languages":[],"graduationDates":[],"fullTimeExperienceMonths":null}
                        """)
                .retrieve().toBodilessEntity();

        String body = """
                {
                  "fields":{"title":"Every condition"},
                  "workRightsRestrictions":[
                    {"kind":"permanent_residency","timing":"current"},
                    {"kind":"work_permission","timing":"current"}
                  ],
                  "languageRequirements":[
                    {"language":"English","level":"fluent"},
                    {"language":"Cantonese","level":"fluent"}
                  ],
                  "graduationConditions":[
                    {"acceptsExpected":false,"windowKind":"cohort","cohortYear":2024},
                    {"acceptsExpected":false,"windowKind":"cohort","cohortYear":2025}
                  ],
                  "experienceCaps":[
                    {"maxMonths":24,"scope":"total_full_time"},
                    {"maxMonths":36,"scope":"total_full_time"}
                  ]
                }
                """;
        JsonNode job = objectMapper.readTree(
                client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(body)
                        .retrieve().toEntity(String.class).getBody()).get("job");
        UUID residencyId = UUID.fromString(job.get("workRightsRestrictions").get(0).get("id").asString());
        UUID permissionId = UUID.fromString(job.get("workRightsRestrictions").get(1).get("id").asString());

        JsonNode match = objectMapper.readTree(client().get()
                .uri("/api/v1/jobs/" + job.get("id").asString() + "/match")
                .retrieve().toEntity(String.class).getBody());
        JsonNode eligibility = match.get("eligibility");
        assertThat(eligibility).hasSize(8);
        assertThat(eligibility.get(0).get("conditionId").asString()).isEqualTo(residencyId.toString());
        assertThat(eligibility.get(0).get("status").asString()).isEqualTo("fail");
        assertThat(eligibility.get(0).get("reasonCode").asString()).isEqualTo("PERMANENT_RESIDENCY_REQUIRED");
        assertThat(eligibility.get(1).get("conditionId").asString()).isEqualTo(permissionId.toString());
        assertThat(eligibility.get(1).get("status").asString()).isEqualTo("unknown");
        assertThat(eligibility.get(1).get("reasonCode").asString()).isEqualTo("PROFILE_FACT_MISSING");

        assertThat(List.of(
                eligibility.get(2).get("conditionId").asString(),
                eligibility.get(3).get("conditionId").asString()))
                .containsExactly(
                        job.get("languageRequirements").get(0).get("id").asString(),
                        job.get("languageRequirements").get(1).get("id").asString());
        assertThat(List.of(
                eligibility.get(4).get("conditionId").asString(),
                eligibility.get(5).get("conditionId").asString()))
                .containsExactly(
                        job.get("graduationConditions").get(0).get("id").asString(),
                        job.get("graduationConditions").get(1).get("id").asString());
        assertThat(List.of(
                eligibility.get(6).get("conditionId").asString(),
                eligibility.get(7).get("conditionId").asString()))
                .containsExactly(
                        job.get("experienceCaps").get(0).get("id").asString(),
                        job.get("experienceCaps").get(1).get("id").asString());
    }

    @Test
    void listCountsMatchTheDetailRows() throws Exception {
        mutableClock.set(Instant.parse("2026-12-01T12:00:00Z"));
        client().patch().uri("/api/v1/profile").contentType(MediaType.APPLICATION_JSON)
                .body("{\"hongKongPermanentResident\":false}")
                .retrieve().toBodilessEntity();

        String body = """
                {"fields":{"title":"Five residency conditions"},"workRightsRestrictions":[
                  {"kind":"permanent_residency"},{"kind":"permanent_residency"},{"kind":"permanent_residency"},
                  {"kind":"permanent_residency"},{"kind":"permanent_residency"}
                ]}
                """;
        String jobId = objectMapper.readTree(
                client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).body(body)
                        .retrieve().toEntity(String.class).getBody()).get("job").get("id").asString();

        JsonNode detail = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve().toEntity(String.class).getBody());
        int conflicts = 0;
        int unknowns = 0;
        for (JsonNode row : detail.get("eligibility")) {
            if ("fail".equals(row.get("status").asString())) {
                conflicts++;
            } else if ("unknown".equals(row.get("status").asString())) {
                unknowns++;
            }
        }
        assertThat(conflicts).isGreaterThan(4);
        assertThat(unknowns).isEqualTo(3);

        JsonNode listed = null;
        for (JsonNode item : objectMapper.readTree(client().get().uri("/api/v1/jobs").retrieve().toEntity(String.class).getBody())) {
            if (jobId.equals(item.get("id").asString())) {
                listed = item;
            }
        }
        assertThat(listed.get("eligibilitySummary").get("conflictCount").asInt()).isEqualTo(conflicts);
        assertThat(listed.get("eligibilitySummary").get("unknownCount").asInt()).isEqualTo(unknowns);
        assertThat(listed.get("eligibilitySummary").get("assessmentDate").asString())
                .isEqualTo(detail.get("assessmentDate").asString());
    }

    @Test
    void reviewOnlyExtractedConditionYieldsUnknownInDetailAndListSummaries() throws Exception {
        String created = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON)
                .body("{\"rawText\":\"Recent graduates welcome.\"}")
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(objectMapper.readTree(created).get("job").get("id").asString());
        jdbc.sql("""
                        UPDATE job SET extraction_reviews=CAST(:r AS jsonb) WHERE id=:id
                        """).param("r", "[{\"field\":\"graduationConditions\",\"origin\":\"extracted\","
                        + "\"reviewState\":\"needs_review\",\"quoteStatus\":\"verified\","
                        + "\"quote\":\"Recent graduates welcome.\",\"reasonCode\":\"QUOTE_MISMATCHES_CONDITION\","
                        + "\"itemId\":\"33333333-3333-4333-8333-333333333333\","
                        + "\"proposal\":{\"kind\":\"graduation\",\"text\":\"Recent graduates\"}}]")
                .param("id", jobId).update();
        JsonNode match = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve().toEntity(String.class).getBody());
        assertThat(match.get("eligibility")).hasSize(4);
        JsonNode graduation = findEligibility(match, "graduation");
        assertThat(graduation.get("status").asString()).isEqualTo("unknown");
        assertThat(graduation.get("reasonCode").asString()).isEqualTo("QUOTE_MISMATCHES_CONDITION");
        assertThat(graduation.get("conditionId").asString()).isEqualTo("33333333-3333-4333-8333-333333333333");
        JsonNode list = objectMapper.readTree(client().get().uri("/api/v1/jobs").retrieve().toEntity(String.class).getBody());
        JsonNode entry = null;
        for (JsonNode item : list) if (jobId.toString().equals(item.get("id").asString())) entry = item;
        assertThat(entry.get("eligibilitySummary").get("unknownCount").asInt()).isEqualTo(4);
    }

    @Test
    void editingConditionListPreservesPendingSuggestionsAndExplicitDismissRemovesOnlyTargetedItem() throws Exception {
        String raw = "Applicants must hold a valid HKID.\nRecent graduates welcome.";
        UUID jobId = UUID.fromString(objectMapper.readTree(client().post().uri("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(java.util.Map.of("rawText", raw)))
                        .retrieve().toEntity(String.class).getBody()).get("job").get("id").asString());
        String id1 = "44444444-4444-4444-8444-444444444444";
        String id2 = "55555555-5555-4555-8555-555555555555";
        String other = "77777777-7777-4777-8777-777777777777";
        String reviews = "["
                + "{\"field\":\"workRightsRestrictions\",\"origin\":\"extracted\",\"reviewState\":\"needs_review\","
                + "\"quoteStatus\":\"verified\",\"quote\":\"Applicants must hold a valid HKID.\","
                + "\"reasonCode\":\"QUOTE_MISMATCHES_CONDITION\",\"itemId\":\"" + id1 + "\","
                + "\"proposal\":{\"kind\":\"work_rights\",\"text\":\"Work permission\"}},"
                + "{\"field\":\"workRightsRestrictions\",\"origin\":\"extracted\",\"reviewState\":\"needs_review\","
                + "\"quoteStatus\":\"verified\",\"quote\":\"Recent graduates welcome.\","
                + "\"reasonCode\":\"QUOTE_MISMATCHES_CONDITION\",\"itemId\":\"" + id2 + "\","
                + "\"proposal\":{\"kind\":\"work_rights\",\"text\":\"Work permission\"}},"
                + "{\"field\":\"workRightsRestrictions\",\"origin\":\"extracted\",\"reviewState\":\"accepted\","
                + "\"quoteStatus\":\"verified\",\"quote\":\"Applicants must hold a valid HKID.\","
                + "\"itemId\":\"66666666-6666-4666-8666-666666666666\"},"
                + "{\"field\":\"workRightsRestrictions\",\"origin\":\"extracted\",\"reviewState\":\"needs_review\","
                + "\"quoteStatus\":\"none\",\"reasonCode\":\"LEGACY_AMBIGUOUS\","
                + "\"proposal\":[{\"kind\":\"work_rights\",\"text\":\"Legacy\"}]},"
                + "{\"field\":\"languageRequirements\",\"origin\":\"extracted\",\"reviewState\":\"needs_review\","
                + "\"quoteStatus\":\"verified\",\"quote\":\"Recent graduates welcome.\","
                + "\"reasonCode\":\"QUOTE_MISMATCHES_CONDITION\",\"itemId\":\"" + other + "\","
                + "\"proposal\":{\"kind\":\"language\",\"text\":\"Fluent English\"}}"
                + "]";
        jdbc.sql("UPDATE job SET extraction_reviews=CAST(:r AS jsonb) WHERE id=:id")
                .param("r", reviews).param("id", jobId).update();

        JsonNode afterPatch = objectMapper.readTree(client().patch().uri("/api/v1/jobs/" + jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"workRightsRestrictions\":[{\"kind\":\"work_permission\"}]}")
                .retrieve().toEntity(String.class).getBody());
        assertThat(afterPatch.get("workRightsRestrictions")).hasSize(1);
        assertThat(reviewKeys(afterPatch)).containsExactlyInAnyOrder(
                "workRightsRestrictions:needs_review:" + id1,
                "workRightsRestrictions:needs_review:" + id2,
                "languageRequirements:needs_review:" + other);

        JsonNode matchBefore = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve().toEntity(String.class).getBody());
        assertThat(conditionIds(matchBefore)).contains(id1, id2, other);

        JsonNode afterDismiss = objectMapper.readTree(client().patch().uri("/api/v1/jobs/" + jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"dismissReviewIds\":[\"" + id1 + "\"]}")
                .retrieve().toEntity(String.class).getBody());
        assertThat(reviewKeys(afterDismiss)).containsExactlyInAnyOrder(
                "workRightsRestrictions:needs_review:" + id2,
                "languageRequirements:needs_review:" + other);
        JsonNode matchAfter = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve().toEntity(String.class).getBody());
        assertThat(conditionIds(matchAfter)).contains(id2, other).doesNotContain(id1);

        JsonNode repeated = objectMapper.readTree(client().patch().uri("/api/v1/jobs/" + jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"dismissReviewIds\":[\"" + id1 + "\",\"99999999-9999-4999-8999-999999999999\"]}")
                .retrieve().toEntity(String.class).getBody());
        assertThat(reviewKeys(repeated)).containsExactlyInAnyOrder(
                "workRightsRestrictions:needs_review:" + id2,
                "languageRequirements:needs_review:" + other);

        assertThatThrownBy(() -> client().patch().uri("/api/v1/jobs/" + jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"dismissReviewIds\":[\"not-a-uuid\"]}")
                .retrieve().toEntity(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> {
                    var r = (RestClientResponseException) ex;
                    assertThat(r.getStatusCode().value()).isEqualTo(400);
                    assertThat(r.getResponseBodyAsString()).contains("VALIDATION_FAILED").contains("dismissReviewIds[0]");
                });
        assertThatThrownBy(() -> client().patch().uri("/api/v1/jobs/" + jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"dismissReviewIds\":\"not-an-array\"}")
                .retrieve().toEntity(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> assertThat(((RestClientResponseException) ex).getStatusCode().value()).isEqualTo(400));
        JsonNode unchanged = objectMapper.readTree(client().get().uri("/api/v1/jobs/" + jobId)
                .retrieve().toEntity(String.class).getBody());
        assertThat(reviewKeys(unchanged)).containsExactlyInAnyOrder(
                "workRightsRestrictions:needs_review:" + id2,
                "languageRequirements:needs_review:" + other);
    }

    private static List<String> reviewKeys(JsonNode job) {
        List<String> keys = new java.util.ArrayList<>();
        for (JsonNode r : job.get("reviews")) {
            keys.add(r.get("field").asString() + ":" + r.get("reviewState").asString() + ":"
                    + (r.hasNonNull("itemId") ? r.get("itemId").asString() : "null"));
        }
        return keys;
    }

    private static List<String> conditionIds(JsonNode match) {
        List<String> ids = new java.util.ArrayList<>();
        for (JsonNode row : match.get("eligibility")) {
            if (row.hasNonNull("conditionId")) ids.add(row.get("conditionId").asString());
        }
        return ids;
    }

    @Test
    void fitReportsInitialReadinessWithoutAModel() throws Exception {
        String noRequirements = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON)
                .body("{\"fields\":{\"title\":\"No requirements\"}}")
                .retrieve().toEntity(String.class).getBody();
        UUID noReqId = UUID.fromString(objectMapper.readTree(noRequirements).get("job").get("id").asString());
        JsonNode missingReq = fit(client().get().uri("/api/v1/jobs/" + noReqId + "/match")
                .retrieve().toEntity(String.class).getBody());
        assertThat(missingReq.get("state").asString()).isEqualTo("unable_to_assess");
        assertThat(missingReq.get("reasonCode").asString()).isEqualTo("FIT_REQUIREMENTS_MISSING");
        assertThat(missingReq.get("refreshing").asBoolean()).isFalse();
        assertThat(missingReq.get("refreshSequence").asLong()).isZero();
        assertThat(missingReq.get("mappings")).isEmpty();
        assertThat(missingReq.get("inputRevision").get("jobRequirementsRevision").asLong()).isEqualTo(1);
        assertThat(missingReq.get("inputRevision").get("confirmedEvidenceRevision").asLong()).isZero();

        String withRequirements = client().post().uri("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"fields":{"title":"Needs evidence"},"requirements":[
                          {"text":"SQL","priority":"must_have"},{"text":"Python","priority":"nice_to_have"}
                        ]}
                        """)
                .retrieve().toEntity(String.class).getBody();
        UUID jobId = UUID.fromString(objectMapper.readTree(withRequirements).get("job").get("id").asString());
        JsonNode missingEvidence = fit(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve().toEntity(String.class).getBody());
        assertThat(missingEvidence.get("state").asString()).isEqualTo("unable_to_assess");
        assertThat(missingEvidence.get("reasonCode").asString()).isEqualTo("FIT_EVIDENCE_MISSING");
        assertThat(missingEvidence.get("mappings")).isEmpty();

        client().post().uri("/api/v1/evidence").contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"kind":"skill","title":"SQL","description":"Built relational queries",
                         "organization":null,"startDate":null,"endDate":null}
                        """).retrieve().toBodilessEntity();
        JsonNode ready = fit(client().get().uri("/api/v1/jobs/" + jobId + "/match")
                .retrieve().toEntity(String.class).getBody());
        assertThat(ready.get("state").asString()).isEqualTo("not_run");
        assertThat(ready.has("reasonCode")).isFalse();
        assertThat(ready.get("refreshing").asBoolean()).isFalse();
        assertThat(ready.get("refreshSequence").asLong()).isZero();
        assertThat(ready.get("mappings")).isEmpty();
        assertThat(ready.get("inputRevision").get("confirmedEvidenceRevision").asLong()).isEqualTo(1);
    }

    private JsonNode fit(String match) throws Exception {
        return objectMapper.readTree(match).get("fit");
    }

    private static JsonNode findEligibility(JsonNode match, String dimension) {
        for (JsonNode row : match.get("eligibility")) {
            if (dimension.equals(row.get("dimension").asString())) {
                return row;
            }
        }
        throw new AssertionError("Missing dimension " + dimension);
    }

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        private final ZoneId zone;

        MutableClock(ZoneId zone) {
            this.zone = zone;
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(zone);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(ZoneId.of("UTC"));
        }
    }
}
