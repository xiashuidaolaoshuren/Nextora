package com.nextora.workspace;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = "ANTHROPIC_API_KEY=")
class ProfileApiTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    private static final UUID USER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void resetProfile() {
        jdbc.sql("DELETE FROM candidate_profile WHERE user_id = :u").param("u", USER).update();
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void freshProfileReturnsAllUnknown() throws Exception {
        String json = client().get().uri("/api/v1/profile").retrieve().toEntity(String.class).getBody();
        JsonNode profile = objectMapper.readTree(json);
        assertThat(profile.get("hongKongPermanentResident").isNull()).isTrue();
        assertThat(profile.get("workPermission").isNull()).isTrue();
        assertThat(profile.get("sponsorshipToStart").isNull()).isTrue();
        assertThat(profile.get("visaStatus").isNull()).isTrue();
        assertThat(profile.get("permissionValidUntil").isNull()).isTrue();
        assertThat(profile.get("restrictionNotes").isNull()).isTrue();
        assertThat(profile.get("graduationDates")).isEmpty();
        assertThat(profile.get("fullTimeExperienceMonths").isNull()).isTrue();
        assertThat(profile.get("languages")).isEmpty();
        assertThat(profile.get("preferredDistricts")).isEmpty();
        assertThat(profile.get("workModes")).isEmpty();
        assertThat(profile.get("preferredEmploymentTypes")).isEmpty();
        assertThat(profile.get("targetRoles")).isEmpty();
        assertThat(profile.get("desiredLevel").isNull()).isTrue();
        assertThat(profile.get("salaryFloorHkdMonthly").isNull()).isTrue();
    }

    @Test
    void patchStoresScalarFacts() throws Exception {
        String body =
                """
                {"hongKongPermanentResident":true,"workPermission":"yes_with_restrictions",
                 "sponsorshipToStart":true,"visaStatus":"Student visa","permissionValidUntil":"2027-08-31",
                 "restrictionNotes":"20 hours per week","fullTimeExperienceMonths":18,
                 "salaryFloorHkdMonthly":22000,"desiredLevel":"entry"}
                """;
        String json = client().patch()
                .uri("/api/v1/profile")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toEntity(String.class)
                .getBody();
        JsonNode p = objectMapper.readTree(json);
        assertThat(p.get("hongKongPermanentResident").asBoolean()).isTrue();
        assertThat(p.get("workPermission").asString()).isEqualTo("yes_with_restrictions");
        assertThat(p.get("sponsorshipToStart").asBoolean()).isTrue();
        assertThat(p.get("visaStatus").asString()).isEqualTo("Student visa");
        assertThat(p.get("permissionValidUntil").asString()).isEqualTo("2027-08-31");
        assertThat(p.get("restrictionNotes").asString()).isEqualTo("20 hours per week");
        assertThat(p.get("fullTimeExperienceMonths").asInt()).isEqualTo(18);
        assertThat(p.get("salaryFloorHkdMonthly").asInt()).isEqualTo(22000);
        assertThat(p.get("desiredLevel").asString()).isEqualTo("entry");
        assertThat(p.get("updatedAt").isNull()).isFalse();

        String again = client().get().uri("/api/v1/profile").retrieve().toEntity(String.class).getBody();
        JsonNode stored = objectMapper.readTree(again);
        assertThat(stored.get("hongKongPermanentResident").asBoolean()).isTrue();
        assertThat(stored.get("workPermission").asString()).isEqualTo("yes_with_restrictions");
        assertThat(stored.get("visaStatus").asString()).isEqualTo("Student visa");
        assertThat(stored.get("permissionValidUntil").asString()).isEqualTo("2027-08-31");
        assertThat(stored.get("fullTimeExperienceMonths").asInt()).isEqualTo(18);
        assertThat(stored.get("salaryFloorHkdMonthly").asInt()).isEqualTo(22000);
        assertThat(stored.get("desiredLevel").asString()).isEqualTo("entry");
    }

    @Test
    void patchRejectsInvalidValues() throws Exception {
        assertPatchInvalid("{\"workPermission\":\"maybe\"}", "workPermission", "UNSUPPORTED_VALUE");
        assertPatchInvalid("{\"desiredLevel\":\"wizard\"}", "desiredLevel", "UNSUPPORTED_VALUE");
        assertPatchInvalid("{\"fullTimeExperienceMonths\":-1}", "fullTimeExperienceMonths", "LESS_THAN_MIN");
        assertPatchInvalid("{\"salaryFloorHkdMonthly\":0}", "salaryFloorHkdMonthly", "LESS_THAN_MIN");
        assertPatchInvalid("{\"nickname\":\"Ada\"}", "nickname", "READ_ONLY");

        String after = client().get().uri("/api/v1/profile").retrieve().toEntity(String.class).getBody();
        JsonNode stored = objectMapper.readTree(after);
        assertThat(stored.get("workPermission").isNull()).isTrue();
        assertThat(stored.get("desiredLevel").isNull()).isTrue();
        assertThat(stored.get("fullTimeExperienceMonths").isNull()).isTrue();
        assertThat(stored.get("salaryFloorHkdMonthly").isNull()).isTrue();
    }

    @Test
    void omissionPreservesAndNullClears() throws Exception {
        patch("{\"workPermission\":\"no\",\"visaStatus\":\"Dependent visa\",\"fullTimeExperienceMonths\":24}");
        patch("{\"salaryFloorHkdMonthly\":30000}");

        JsonNode afterSecond = getProfile();
        assertThat(afterSecond.get("workPermission").asString()).isEqualTo("no");
        assertThat(afterSecond.get("visaStatus").asString()).isEqualTo("Dependent visa");
        assertThat(afterSecond.get("fullTimeExperienceMonths").asInt()).isEqualTo(24);
        assertThat(afterSecond.get("salaryFloorHkdMonthly").asInt()).isEqualTo(30000);

        patch("{\"workPermission\":null}");
        JsonNode cleared = getProfile();
        assertThat(cleared.get("workPermission").isNull()).isTrue();
        assertThat(cleared.get("visaStatus").asString()).isEqualTo("Dependent visa");
        assertThat(cleared.get("fullTimeExperienceMonths").asInt()).isEqualTo(24);

        patch("{\"fullTimeExperienceMonths\":0}");
        JsonNode zero = getProfile();
        assertThat(zero.get("fullTimeExperienceMonths").isNull()).isFalse();
        assertThat(zero.get("fullTimeExperienceMonths").asInt()).isEqualTo(0);

        patch("{\"fullTimeExperienceMonths\":null}");
        assertThat(getProfile().get("fullTimeExperienceMonths").isNull()).isTrue();
    }

    @Test
    void graduationDatesReplacedWholesaleAndExpectedStaysExpected() throws Exception {
        String body =
                """
                {"graduationDates":[
                  {"degreeLevel":"bachelor","status":"completed","year":2026,"month":6},
                  {"degreeLevel":"master","status":"expected","year":2020,"month":12,"day":15}
                ]}
                """;
        JsonNode p = patch(body);
        JsonNode dates = p.get("graduationDates");
        assertThat(dates).hasSize(2);
        assertThat(dates.get(0).get("degreeLevel").asString()).isEqualTo("bachelor");
        assertThat(dates.get(0).get("status").asString()).isEqualTo("completed");
        assertThat(dates.get(0).get("year").asInt()).isEqualTo(2026);
        assertThat(dates.get(0).get("month").asInt()).isEqualTo(6);
        assertThat(dates.get(0).get("day").isNull()).isTrue();
        assertThat(dates.get(1).get("degreeLevel").asString()).isEqualTo("master");
        assertThat(dates.get(1).get("day").asInt()).isEqualTo(15);

        JsonNode stored = getProfile().get("graduationDates");
        assertThat(stored).hasSize(2);
        assertThat(stored.get(1).get("status").asString()).isEqualTo("expected");

        patch(
                "{\"graduationDates\":[{\"degreeLevel\":\"doctorate\",\"status\":\"completed\",\"year\":2019,\"month\":5}]}");
        JsonNode replaced = getProfile().get("graduationDates");
        assertThat(replaced).hasSize(1);
        assertThat(replaced.get(0).get("degreeLevel").asString()).isEqualTo("doctorate");

        patch("{\"graduationDates\":null}");
        assertThat(getProfile().get("graduationDates")).isEmpty();
    }

    @Test
    void educationEntryValidation() {
        assertPatchInvalid(
                "{\"graduationDates\":[{\"degreeLevel\":\"bachelor\",\"status\":\"completed\",\"year\":2026,\"month\":13}]}",
                "graduationDates[0].month",
                "INVALID_DATE");
        assertPatchInvalid(
                "{\"graduationDates\":[{\"degreeLevel\":\"bachelor\",\"status\":\"completed\",\"year\":2026,\"month\":4,\"day\":31}]}",
                "graduationDates[0].day",
                "INVALID_DATE");
        assertPatchInvalid(
                "{\"graduationDates\":[{\"degreeLevel\":\"bachelor\",\"status\":\"completed\",\"year\":1850,\"month\":6}]}",
                "graduationDates[0].year",
                "INVALID_DATE");
        assertPatchInvalid(
                "{\"graduationDates\":[{\"degreeLevel\":\"bachelor\",\"status\":\"completed\",\"year\":2026}]}",
                "graduationDates[0].month",
                "INVALID_DATE");
        assertPatchInvalid(
                "{\"graduationDates\":[{\"degreeLevel\":\"phd\",\"status\":\"completed\",\"year\":2026,\"month\":6}]}",
                "graduationDates[0].degreeLevel",
                "UNSUPPORTED_VALUE");
        assertPatchInvalid(
                "{\"graduationDates\":[{\"degreeLevel\":\"bachelor\",\"status\":\"nearly\",\"year\":2026,\"month\":6}]}",
                "graduationDates[0].status",
                "UNSUPPORTED_VALUE");
        assertPatchInvalid("{\"permissionValidUntil\":\"31/12/2027\"}", "permissionValidUntil", "INVALID_DATE");
    }

    @Test
    void languagesReplacedAndValidated() throws Exception {
        JsonNode p = patch(
                "{\"languages\":[{\"language\":\"english\",\"level\":\"fluent\"},{\"language\":\"mandarin\",\"level\":\"none\"},{\"language\":\"cantonese\",\"level\":\"conversational\"}]}");
        JsonNode langs = p.get("languages");
        assertThat(langs).hasSize(3);
        assertThat(langs.get(1).get("language").asString()).isEqualTo("mandarin");
        assertThat(langs.get(1).get("level").asString()).isEqualTo("none");
        assertThat(getProfile().get("languages")).hasSize(3);

        patch("{\"languages\":[{\"language\":\"english\",\"level\":\"proficient\"}]}");
        JsonNode replaced = getProfile().get("languages");
        assertThat(replaced).hasSize(1);
        assertThat(replaced.get(0).get("level").asString()).isEqualTo("proficient");

        assertPatchInvalid(
                "{\"languages\":[{\"language\":\"english\",\"level\":\"expert\"}]}",
                "languages[0].level",
                "UNSUPPORTED_VALUE");
        assertPatchInvalid(
                "{\"languages\":[{\"language\":\"english\",\"level\":\"fluent\"},{\"language\":\"English\",\"level\":\"basic\"}]}",
                "languages[1].language",
                "DUPLICATE");
        assertPatchInvalid("{\"languages\":[{\"language\":\" \",\"level\":\"fluent\"}]}", "languages[0].language", "BLANK");

        assertThat(getProfile().get("languages")).hasSize(1);

        patch("{\"languages\":null}");
        assertThat(getProfile().get("languages")).isEmpty();
    }

    @Test
    void preferenceListsReplacedAndValidated() throws Exception {
        JsonNode p = patch(
                "{\"preferredDistricts\":[\"Central\",\"Kwun Tong\"],\"workModes\":[\"hybrid\",\"onsite\"],"
                        + "\"preferredEmploymentTypes\":[\"full_time\",\"contract\"],"
                        + "\"targetRoles\":[\"Data analyst\",\"Junior software engineer\"]}");
        assertThat(p.get("preferredDistricts")).hasSize(2);
        assertThat(p.get("preferredDistricts").get(1).asString()).isEqualTo("Kwun Tong");
        assertThat(p.get("workModes").get(0).asString()).isEqualTo("hybrid");
        assertThat(p.get("preferredEmploymentTypes")).hasSize(2);
        assertThat(p.get("targetRoles").get(0).asString()).isEqualTo("Data analyst");

        patch("{\"preferredDistricts\":[\"Central\"]}");
        assertThat(getProfile().get("preferredDistricts")).hasSize(1);
        assertThat(getProfile().get("workModes")).hasSize(2);

        assertPatchInvalid("{\"workModes\":[\"wfh\"]}", "workModes[0]", "UNSUPPORTED_VALUE");
        assertPatchInvalid(
                "{\"preferredEmploymentTypes\":[\"gig\"]}", "preferredEmploymentTypes[0]", "UNSUPPORTED_VALUE");
        assertPatchInvalid(
                "{\"preferredDistricts\":[\"Central\",\" central \"]}", "preferredDistricts[1]", "DUPLICATE");
        assertPatchInvalid(
                "{\"targetRoles\":[\"Data analyst\",\"data analyst\"]}", "targetRoles[1]", "DUPLICATE");
        assertPatchInvalid("{\"workModes\":[\"onsite\",\"onsite\"]}", "workModes[1]", "DUPLICATE");
        assertPatchInvalid("{\"preferredDistricts\":[\"  \"]}", "preferredDistricts[0]", "BLANK");

        assertThat(getProfile().get("preferredDistricts")).hasSize(1);

        patch(
                "{\"preferredDistricts\":null,\"workModes\":null,\"preferredEmploymentTypes\":null,\"targetRoles\":null}");
        JsonNode cleared = getProfile();
        assertThat(cleared.get("preferredDistricts")).isEmpty();
        assertThat(cleared.get("workModes")).isEmpty();
        assertThat(cleared.get("preferredEmploymentTypes")).isEmpty();
        assertThat(cleared.get("targetRoles")).isEmpty();
    }

    @Test
    void statementTruthTableAppliesOnlyStatedFacts() throws Exception {
        patch("{\"visaStatus\":\"Note kept\",\"fullTimeExperienceMonths\":12}");

        JsonNode a = postStatement("hk_permanent_resident");
        assertThat(a.get("hongKongPermanentResident").asBoolean()).isTrue();
        assertThat(a.get("workPermission").asString()).isEqualTo("yes");
        assertThat(a.get("sponsorshipToStart").asBoolean()).isFalse();
        assertThat(a.get("visaStatus").asString()).isEqualTo("Note kept");
        assertThat(a.get("fullTimeExperienceMonths").asInt()).isEqualTo(12);

        JsonNode a2 = postStatement("hk_permanent_resident");
        assertThat(a2.get("workPermission").asString()).isEqualTo("yes");

        JsonNode c = postStatement("non_resident_needs_sponsorship");
        assertThat(c.get("hongKongPermanentResident").asBoolean()).isFalse();
        assertThat(c.get("sponsorshipToStart").asBoolean()).isTrue();
        assertThat(c.get("workPermission").asString()).isEqualTo("yes");

        JsonNode b = postStatement("non_resident_with_work_permission");
        assertThat(b.get("hongKongPermanentResident").asBoolean()).isFalse();
        assertThat(b.get("workPermission").asString()).isEqualTo("yes");
        assertThat(b.get("sponsorshipToStart").asBoolean()).isFalse();

        patch("{\"desiredLevel\":\"mid\"}");
        JsonNode d = postStatement("other_or_not_sure");
        assertThat(d.get("desiredLevel").asString()).isEqualTo("mid");
        assertThat(d.get("hongKongPermanentResident").asBoolean()).isFalse();
        assertThat(d.get("sponsorshipToStart").asBoolean()).isFalse();
        assertThat(d.get("workPermission").asString()).isEqualTo("yes");

        assertThatThrownBy(() -> client().post()
                        .uri("/api/v1/profile/work-rights-statement")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"statementId\":\"telepath\"}")
                        .retrieve()
                        .toEntity(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> {
                    var r = (RestClientResponseException) ex;
                    assertThat(r.getStatusCode().value()).isEqualTo(400);
                    assertThat(r.getResponseBodyAsString())
                            .contains("VALIDATION_FAILED")
                            .contains("statementId")
                            .contains("UNSUPPORTED_VALUE");
                });
    }

    private JsonNode postStatement(String statementId) throws Exception {
        String json = client().post()
                .uri("/api/v1/profile/work-rights-statement")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"statementId\":\"" + statementId + "\"}")
                .retrieve()
                .toEntity(String.class)
                .getBody();
        return objectMapper.readTree(json);
    }

    private JsonNode patch(String body) throws Exception {
        String json = client().patch()
                .uri("/api/v1/profile")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toEntity(String.class)
                .getBody();
        return objectMapper.readTree(json);
    }

    private JsonNode getProfile() throws Exception {
        String json = client().get().uri("/api/v1/profile").retrieve().toEntity(String.class).getBody();
        return objectMapper.readTree(json);
    }

    private void assertPatchInvalid(String body, String field, String code) {
        assertThatThrownBy(() -> client().patch()
                        .uri("/api/v1/profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .toEntity(String.class))
                .isInstanceOf(RestClientResponseException.class)
                .satisfies(ex -> {
                    var r = (RestClientResponseException) ex;
                    assertThat(r.getStatusCode().value()).isEqualTo(400);
                    assertThat(r.getResponseBodyAsString()).contains("VALIDATION_FAILED");
                    assertThat(r.getResponseBodyAsString()).contains(field).contains(code);
                });
    }
}
