package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class EvidenceApiTest {

    @Container @ServiceConnection
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @LocalServerPort int port;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcClient jdbc;
    @Autowired com.nextora.workspace.evidence.EvidenceService evidenceService;

    @Test
    void manualCreateIsExplicitApprovalAndAdvancesRevision() throws Exception {
        long before = revision();
        var response = client().post().uri("/api/v1/evidence")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"kind":"skill","title":"Java services","description":"Built Spring services",
                         "organization":null,"startDate":"2023","endDate":null}
                        """)
                .retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        JsonNode item = objectMapper.readTree(response.getBody());
        assertThat(item.get("status").asString()).isEqualTo("confirmed");
        assertThat(item.get("source").asString()).isEqualTo("manual");
        assertThat(item.get("cvVersionId").isNull()).isTrue();
        assertThat(item.get("title").asString()).isEqualTo("Java services");
        assertThat(item.get("startDate").asString()).isEqualTo("2023");
        assertThat(revision()).isEqualTo(before + 1);
    }

    @Test
    void listReturnsOnlyOwnItemsInStableOrder() throws Exception {
        otherCandidate();
        insertEvidence(OTHER, UUID.randomUUID(), "skill", "Foreign", "Not mine", "manual", "confirmed", null);
        UUID first = create("First", "One");
        UUID second = create("Second", "Two");

        var response = client().get().uri("/api/v1/evidence").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        JsonNode list = objectMapper.readTree(response.getBody());
        assertThat(list.isArray()).isTrue();
        var ids = new java.util.ArrayList<UUID>();
        list.forEach(node -> ids.add(UUID.fromString(node.get("id").asString())));
        assertThat(ids).contains(first, second);
        assertThat(list.findValues("title").stream().map(JsonNode::asString).toList()).doesNotContain("Foreign");
        assertThat(ids).isEqualTo(jdbc.sql("""
                SELECT id FROM evidence_item WHERE user_id=:u AND (source_closed IS FALSE OR status='confirmed')
                ORDER BY created_at DESC, id DESC
                """).param("u", OWNER).query(UUID.class).list());
        for (int i = 0; i + 1 < ids.size(); i++) assertThat(ids.get(i)).isNotEqualTo(ids.get(i + 1));
    }

    private UUID create(String title, String description) throws Exception {
        var response = client().post().uri("/api/v1/evidence").contentType(MediaType.APPLICATION_JSON)
                .body("{\"kind\":\"skill\",\"title\":\"" + title + "\",\"description\":\"" + description + "\"}")
                .retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString(objectMapper.readTree(response.getBody()).get("id").asString());
    }

    @Test
    void detailIsOwnerScopedAndMissingLooksLikeForeign() throws Exception {
        otherCandidate();
        UUID own = create("Own detail", "Visible");
        var found = client().get().uri("/api/v1/evidence/{id}", own).retrieve().toEntity(String.class);
        assertThat(found.getStatusCode().value()).isEqualTo(200);
        assertThat(objectMapper.readTree(found.getBody()).get("title").asString()).isEqualTo("Own detail");

        UUID foreign = UUID.randomUUID();
        insertEvidence(OTHER, foreign, "skill", "Foreign detail", "Hidden", "manual", "confirmed", null);
        var missing = notFound(UUID.randomUUID());
        var foreignProblem = notFound(foreign);
        assertThat(missing.get("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(foreignProblem.get("code").asString()).isEqualTo("NOT_FOUND");
        assertThat(foreignProblem.get("title").asString()).isEqualTo(missing.get("title").asString());
        assertThat(foreignProblem.has("errors")).isEqualTo(missing.has("errors"));

        assertThat(failure(() -> client().patch().uri("/api/v1/evidence/{id}", foreign)
                .contentType(MediaType.APPLICATION_JSON).body("{\"title\":\"Foreign edit\"}")
                .retrieve().toBodilessEntity())).isEqualTo(404);
        assertThat(failure(() -> client().post().uri("/api/v1/evidence/{id}/review", foreign)
                .contentType(MediaType.APPLICATION_JSON).body("{\"decision\":\"confirm\"}")
                .retrieve().toBodilessEntity())).isEqualTo(404);
        assertThat(jdbc.sql("SELECT title FROM evidence_item WHERE id=:id").param("id", foreign)
                .query(String.class).single()).isEqualTo("Foreign detail");
    }

    private int failure(Runnable call) {
        try {
            call.run();
            throw new AssertionError("expected failure");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            return e.getStatusCode().value();
        }
    }

    private JsonNode notFound(UUID id) {
        try {
            client().get().uri("/api/v1/evidence/{id}", id).retrieve().toBodilessEntity();
            throw new AssertionError("expected 404");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(404);
            try {
                return objectMapper.readTree(e.getResponseBodyAsString());
            } catch (Exception parse) {
                throw new AssertionError(parse);
            }
        }
    }

    @Test
    void confirmedSnapshotContainsOnlyConfirmedFitInputs() throws Exception {
        UUID confirmed = create("Snapshot claim", "Confirmed input");
        UUID suggested = UUID.randomUUID();
        UUID rejected = UUID.randomUUID();
        insertEvidence(OWNER, suggested, "skill", "Suggestion", "Not approved", "manual", "suggested", null);
        insertEvidence(OWNER, rejected, "skill", "Rejected", "Declined", "manual", "rejected", null);

        var snapshot = evidenceService.confirmedSnapshot();
        assertThat(snapshot.revision()).isEqualTo(revision());
        var ids = snapshot.items().stream().map(com.nextora.workspace.llm.FitSource.Claim::id).toList();
        assertThat(ids).contains(confirmed).doesNotContain(suggested, rejected)
                .isEqualTo(jdbc.sql("SELECT id FROM evidence_item WHERE user_id=:u AND status='confirmed' ORDER BY id")
                        .param("u", OWNER).query(UUID.class).list());
        assertThat(snapshot.items()).allSatisfy(claim -> {
            assertThat(claim.kind()).isNotBlank();
            assertThat(claim.title()).isNotBlank();
            assertThat(claim.description()).isNotBlank();
        });
    }

    @Test
    void patchKeepsOmissionClearsNullAndBumpsOnlyFitChanges() throws Exception {
        UUID id = create("Patch base", "Original description");
        jdbc.sql("UPDATE evidence_item SET organization='Acme', start_date='2020' WHERE user_id=:u AND id=:id")
                .param("u", OWNER).param("id", id).update();
        long before = revision();

        var withheld = patch(id, "{\"title\":\"Patch base\"}");
        assertThat(withheld.getStatusCode().value()).isEqualTo(200);
        assertThat(revision()).isEqualTo(before);

        var titleOnly = patch(id, "{\"title\":\"Patched title\"}");
        assertThat(titleOnly.getStatusCode().value()).isEqualTo(200);
        JsonNode item = objectMapper.readTree(titleOnly.getBody());
        assertThat(item.get("title").asString()).isEqualTo("Patched title");
        assertThat(item.get("organization").asString()).isEqualTo("Acme");
        assertThat(item.get("startDate").asString()).isEqualTo("2020");
        assertThat(revision()).isEqualTo(before + 1);

        patch(id, "{\"organization\":null,\"startDate\":null}");
        assertThat(revision()).isEqualTo(before + 1);
        var cleared = objectMapper.readTree(
                client().get().uri("/api/v1/evidence/{id}", id).retrieve().toEntity(String.class).getBody());
        assertThat(cleared.get("organization").isNull()).isTrue();
        assertThat(cleared.get("startDate").isNull()).isTrue();

        long rows = count();
        assertError(rejectedPatch(id, "{\"status\":\"suggested\"}"), "status", "READ_ONLY");
        assertError(rejectedPatch(id, "{\"title\":null}"), "title", "BLANK");
        assertError(rejectedPatch(id, "{\"endDate\":\"2024-02-30\"}"), "endDate", "INVALID_DATE");
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(count()).isEqualTo(rows);

        UUID rejected = UUID.randomUUID();
        insertEvidence(OWNER, rejected, "skill", "Closed", "Rejected row", "manual", "rejected", null);
        var conflict = patchError(rejected, "{\"title\":\"Cannot edit\"}");
        assertThat(conflict.get("code").asString()).isEqualTo("EVIDENCE_STATE_CONFLICT");
    }

    private org.springframework.http.ResponseEntity<String> patch(UUID id, String body) {
        return client().patch().uri("/api/v1/evidence/{id}", id)
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().toEntity(String.class);
    }

    private JsonNode rejectedPatch(UUID id, String body) {
        try {
            patch(id, body);
            throw new AssertionError("expected 400");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(400);
            try {
                return objectMapper.readTree(e.getResponseBodyAsString());
            } catch (Exception parse) {
                throw new AssertionError(parse);
            }
        }
    }

    private JsonNode patchError(UUID id, String body) {
        try {
            patch(id, body);
            throw new AssertionError("expected conflict");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(409);
            try {
                return objectMapper.readTree(e.getResponseBodyAsString());
            } catch (Exception parse) {
                throw new AssertionError(parse);
            }
        }
    }

    @Test
    void confirmSuggestionOptionallyWithEditsInOneRevisionChange() throws Exception {
        UUID suggested = UUID.randomUUID();
        insertEvidence(OWNER, suggested, "skill", "Suggested skill", "Original text", "cv_import", "suggested",
                insertCv(OWNER, UUID.randomUUID()));
        long before = revision();

        var plain = review(suggested, "{\"decision\":\"confirm\"}");
        assertThat(plain.getStatusCode().value()).isEqualTo(204);
        JsonNode confirmed = item(suggested);
        assertThat(confirmed.get("status").asString()).isEqualTo("confirmed");
        assertThat(confirmed.get("title").asString()).isEqualTo("Suggested skill");
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(evidenceService.confirmedSnapshot().items())
                .anySatisfy(claim -> assertThat(claim.id()).isEqualTo(suggested));

        UUID editedSuggestion = UUID.randomUUID();
        insertEvidence(OWNER, editedSuggestion, "skill", "Draft", "Draft text", "cv_import", "suggested",
                insertCv(OWNER, UUID.randomUUID()));
        long afterFirst = revision();
        var edited = review(editedSuggestion,
                "{\"decision\":\"confirm\",\"edits\":{\"title\":\" Edited \",\"description\":\"Refined\"}}");
        assertThat(edited.getStatusCode().value()).isEqualTo(204);
        JsonNode editedItem = item(editedSuggestion);
        assertThat(editedItem.get("status").asString()).isEqualTo("confirmed");
        assertThat(editedItem.get("title").asString()).isEqualTo(" Edited ");
        assertThat(editedItem.get("description").asString()).isEqualTo("Refined");
        assertThat(revision()).isEqualTo(afterFirst + 1);

        UUID bad = UUID.randomUUID();
        insertEvidence(OWNER, bad, "skill", "Bad", "Bad edit", "cv_import", "suggested",
                insertCv(OWNER, UUID.randomUUID()));
        long afterSecond = revision();
        assertError(reviewRejected(bad,
                "{\"decision\":\"confirm\",\"edits\":{\"title\":\"  \"}}"), "title", "BLANK");
        assertThat(item(bad).get("status").asString()).isEqualTo("suggested");
        assertThat(revision()).isEqualTo(afterSecond);

        UUID rejectedRow = UUID.randomUUID();
        insertEvidence(OWNER, rejectedRow, "skill", "Closed", "Closed", "manual", "rejected", null);
        assertThat(reviewConflict(rejectedRow, "{\"decision\":\"confirm\"}").get("code").asString())
                .isEqualTo("EVIDENCE_STATE_CONFLICT");
    }

    @Test
    void reviewRequiresDecision() throws Exception {
        for (String body : new String[]{"{}", "{\"decision\":null}"}) {
            UUID suggested = UUID.randomUUID();
            insertEvidence(OWNER, suggested, "skill", "Awaiting review", "Draft text", "cv_import", "suggested",
                    insertCv(OWNER, UUID.randomUUID()));
            long before = revision();
            long rows = count();

            assertFieldError(reviewRejected(suggested, body), "decision", "MISSING");

            assertThat(item(suggested).get("status").asString()).isEqualTo("suggested");
            assertThat(item(suggested).get("title").asString()).isEqualTo("Awaiting review");
            assertThat(revision()).isEqualTo(before);
            assertThat(count()).isEqualTo(rows);
            assertThat(evidenceService.confirmedSnapshot().items())
                    .noneSatisfy(claim -> assertThat(claim.id()).isEqualTo(suggested));
        }
    }

    @Test
    void serviceNeverConfirmsAnUnrecognizedDecision() throws Exception {
        for (String decision : new String[]{null, "bogus"}) {
            UUID suggested = UUID.randomUUID();
            insertEvidence(OWNER, suggested, "skill", "Direct review draft", "Draft text", "cv_import", "suggested",
                    insertCv(OWNER, UUID.randomUUID()));
            long before = revision();

            assertThatThrownBy(() -> evidenceService.review(suggested,
                    new com.nextora.workspace.evidence.EvidenceDtos.ReviewRequest(decision, null)))
                    .isInstanceOf(com.nextora.workspace.common.api.ValidationFailure.class);

            assertThat(item(suggested).get("status").asString()).isEqualTo("suggested");
            assertThat(revision()).isEqualTo(before);
        }
    }

    @Test
    void missingEvidenceKindIsRejectedAtomically() throws Exception {
        long rows = count();
        assertFieldError(rejected("""
                {"title":"No kind","description":"Built services"}
                """), "kind", "MISSING");
        assertFieldError(rejected("""
                {"kind":null,"title":"Null kind","description":"Built services"}
                """), "kind", "MISSING");
        assertThat(count()).isEqualTo(rows);

        UUID confirmed = create("Keep kind", "Original description");
        long before = revision();
        assertFieldError(rejectedPatch(confirmed, "{\"kind\":null}"), "kind", "MISSING");
        assertFieldError(rejectedPatch(confirmed, "{\"kind\":null,\"title\":\"Changed\"}"), "kind", "MISSING");
        assertThat(item(confirmed).get("title").asString()).isEqualTo("Keep kind");
        assertThat(revision()).isEqualTo(before);

        UUID suggested = UUID.randomUUID();
        insertEvidence(OWNER, suggested, "skill", "Draft", "Draft text", "cv_import", "suggested",
                insertCv(OWNER, UUID.randomUUID()));
        assertFieldError(reviewRejected(suggested,
                "{\"decision\":\"confirm\",\"edits\":{\"kind\":null}}"), "kind", "MISSING");
        assertFieldError(reviewRejected(suggested,
                "{\"decision\":\"confirm\",\"edits\":{\"kind\":null,\"title\":\"Changed\"}}"), "kind", "MISSING");
        assertThat(item(suggested).get("status").asString()).isEqualTo("suggested");
        assertThat(item(suggested).get("title").asString()).isEqualTo("Draft");
        assertThat(revision()).isEqualTo(before);
    }

    private void assertFieldError(JsonNode problem, String field, String code) {
        assertThat(problem.get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(problem.get("errors")).anySatisfy(error -> {
            assertThat(error.get("field").asString()).isEqualTo(field);
            assertThat(error.get("code").asString()).isEqualTo(code);
        });
    }

    private org.springframework.http.ResponseEntity<String> review(UUID id, String body) {
        return client().post().uri("/api/v1/evidence/{id}/review", id)
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().toEntity(String.class);
    }

    private JsonNode reviewRejected(UUID id, String body) {
        try {
            review(id, body);
            throw new AssertionError("expected 400");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(400);
            try {
                return objectMapper.readTree(e.getResponseBodyAsString());
            } catch (Exception parse) {
                throw new AssertionError(parse);
            }
        }
    }

    private JsonNode reviewConflict(UUID id, String body) {
        try {
            review(id, body);
            throw new AssertionError("expected conflict");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(409);
            try {
                return objectMapper.readTree(e.getResponseBodyAsString());
            } catch (Exception parse) {
                throw new AssertionError(parse);
            }
        }
    }

    private JsonNode item(UUID id) throws Exception {
        return objectMapper.readTree(
                client().get().uri("/api/v1/evidence/{id}", id).retrieve().toEntity(String.class).getBody());
    }

    @Test
    void rejectSuggestionLeavesFitUnchanged() throws Exception {
        UUID suggested = UUID.randomUUID();
        insertEvidence(OWNER, suggested, "skill", "Reject me", "Not wanted", "cv_import", "suggested",
                insertCv(OWNER, UUID.randomUUID()));
        long before = revision();

        var response = review(suggested, "{\"decision\":\"reject\"}");
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(item(suggested).get("status").asString()).isEqualTo("rejected");
        assertThat(revision()).isEqualTo(before);
        assertThat(evidenceService.confirmedSnapshot().items())
                .noneSatisfy(claim -> assertThat(claim.id()).isEqualTo(suggested));

        assertThat(reviewConflict(suggested, "{\"decision\":\"reject\"}").get("code").asString())
                .isEqualTo("EVIDENCE_STATE_CONFLICT");
        assertError(reviewRejected(suggested, "{\"decision\":\"reject\",\"edits\":{\"title\":\"Nope\"}}"),
                "edits", "INVALID");

        UUID confirmed = create("Already confirmed", "Confirmed");
        assertThat(reviewConflict(confirmed, "{\"decision\":\"reject\"}").get("code").asString())
                .isEqualTo("EVIDENCE_STATE_CONFLICT");
    }

    @Test
    void withdrawConfirmedClaimRemovesFitSupportExactlyOnce() throws Exception {
        UUID confirmed = create("Withdraw me", "Confirmed support");
        long before = revision();

        var response = review(confirmed, "{\"decision\":\"withdraw\"}");
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(item(confirmed).get("status").asString()).isEqualTo("rejected");
        assertThat(revision()).isEqualTo(before + 1);
        assertThat(evidenceService.confirmedSnapshot().items())
                .noneSatisfy(claim -> assertThat(claim.id()).isEqualTo(confirmed));

        assertThat(reviewConflict(confirmed, "{\"decision\":\"withdraw\"}").get("code").asString())
                .isEqualTo("EVIDENCE_STATE_CONFLICT");
        assertThat(revision()).isEqualTo(before + 1);

        UUID suggested = UUID.randomUUID();
        insertEvidence(OWNER, suggested, "skill", "Still suggested", "Open", "manual", "suggested", null);
        assertThat(reviewConflict(suggested, "{\"decision\":\"withdraw\"}").get("code").asString())
                .isEqualTo("EVIDENCE_STATE_CONFLICT");
        assertError(reviewRejected(confirmed, "{\"decision\":\"withdraw\",\"edits\":{\"title\":\"X\"}}"),
                "edits", "INVALID");
    }

    @Test
    void realEvidenceResponsesMatchThePublishedOpenApiContract() throws Exception {
        String spec = client().get().uri("/api/v1/openapi.yaml").retrieve().body(String.class);
        JsonNode contract = objectMapper.valueToTree(new org.yaml.snakeyaml.Yaml().load(spec));
        JsonNode paths = contract.get("paths");
        assertThat(paths.has("/evidence")).isTrue();
        assertThat(paths.has("/evidence/{id}")).isTrue();
        assertThat(paths.has("/evidence/{id}/review")).isTrue();

        var created = client().post().uri("/api/v1/evidence").contentType(MediaType.APPLICATION_JSON)
                .body("{\"kind\":\"skill\",\"title\":\"Contract\",\"description\":\"Shape check\"}")
                .retrieve().toEntity(String.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertJson(contract, paths.get("/evidence").get("post").get("responses").get("201"), objectMapper.readTree(created.getBody()));
        UUID id = UUID.fromString(objectMapper.readTree(created.getBody()).get("id").asString());

        var list = client().get().uri("/api/v1/evidence").retrieve().toEntity(String.class);
        assertJson(contract, paths.get("/evidence").get("get").get("responses").get("200"), objectMapper.readTree(list.getBody()));
        var item = client().get().uri("/api/v1/evidence/{id}", id).retrieve().toEntity(String.class);
        assertJson(contract, paths.get("/evidence/{id}").get("get").get("responses").get("200"), objectMapper.readTree(item.getBody()));
        var patched = patch(id, "{\"organization\":\"Acme\"}");
        assertJson(contract, paths.get("/evidence/{id}").get("patch").get("responses").get("200"), objectMapper.readTree(patched.getBody()));
        assertThat(review(id, "{\"decision\":\"withdraw\"}").getStatusCode().value()).isEqualTo(204);

        var missing = notFound(UUID.randomUUID());
        assertShape(contract, contract.at("/components/schemas/Problem"), missing);
        var conflict = reviewConflict(id, "{\"decision\":\"withdraw\"}");
        assertShape(contract, contract.at("/components/schemas/Problem"), conflict);
    }

    private void assertJson(JsonNode contract, JsonNode responseSpec, JsonNode value) {
        var content = resolve(contract, responseSpec).get("content").get("application/json");
        assertThat(content).isNotNull();
        assertShape(contract, content.get("schema"), value);
    }

    private static JsonNode resolve(JsonNode contract, JsonNode node) {
        var ref = node.get("$ref");
        return ref == null ? node : contract.at(ref.asString().substring(1));
    }

    private static void assertShape(JsonNode contract, JsonNode schema, JsonNode value) {
        schema = resolve(contract, schema);
        if (value == null || value.isNull()) {
            assertThat(schema.path("nullable").asBoolean(false)).isTrue();
            return;
        }
        if (schema.has("oneOf")) {
            for (var choice : schema.get("oneOf")) {
                try {
                    assertShape(contract, choice, value);
                    return;
                } catch (AssertionError ignored) {
                    // try the next variant
                }
            }
            throw new AssertionError("No variant matched: " + value);
        }
        switch (schema.get("type").asString()) {
            case "object" -> {
                assertThat(value.isObject()).isTrue();
                var properties = schema.get("properties");
                for (var required : schema.path("required").values()) assertThat(value.has(required.asString())).isTrue();
                for (String field : value.propertyNames()) {
                    var property = properties.get(field);
                    if (property != null) assertShape(contract, property, value.get(field));
                    else assertThat(schema.path("additionalProperties").asBoolean(true)).isTrue();
                }
            }
            case "array" -> {
                assertThat(value.isArray()).isTrue();
                for (var element : value.values()) assertShape(contract, schema.get("items"), element);
            }
            case "string" -> {
                assertThat(value.isString()).isTrue();
                if (schema.has("enum")) assertThat(schema.get("enum").values()).contains(value);
                if ("uuid".equals(schema.path("format").asString())) UUID.fromString(value.asString());
            }
            case "boolean" -> assertThat(value.isBoolean()).isTrue();
            case "integer" -> assertThat(value.isIntegralNumber()).isTrue();
            default -> throw new AssertionError("Unexpected contract type: " + schema);
        }
    }

    @Test
    void invalidCreateFieldsAreRejectedWithoutWriting() throws Exception {
        long before = revision();
        long rows = count();

        assertError(rejected("""
                {"kind":"skill","title":"Java","description":"Built services","source":"cv_import"}
                """), "source", "READ_ONLY");
        assertError(rejected("""
                {"kind":"hobby","title":"Java","description":"Built services"}
                """), "kind", "INVALID");
        assertError(rejected("""
                {"kind":"skill","title":" ","description":"Built services"}
                """), "title", "BLANK");
        assertError(rejected("""
                {"kind":"skill","title":"Java","description":"Built services","startDate":"2024-13"}
                """), "startDate", "INVALID_DATE");
        assertError(rejected("""
                {"kind":"skill","title":"Java","description":"Built services","endDate":"2024-02-30"}
                """), "endDate", "INVALID_DATE");

        assertThat(revision()).isEqualTo(before);
        assertThat(count()).isEqualTo(rows);
    }

    private JsonNode rejected(String body) {
        try {
            client().post().uri("/api/v1/evidence").contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().toBodilessEntity();
            throw new AssertionError("expected 400");
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(400);
            try {
                return objectMapper.readTree(e.getResponseBodyAsString());
            } catch (Exception parse) {
                throw new AssertionError(parse);
            }
        }
    }

    private void assertError(JsonNode problem, String field, String code) {
        assertThat(problem.get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(problem.get("errors").findValues("field"))
                .anySatisfy(node -> assertThat(node.asString()).isEqualTo(field));
        assertThat(problem.get("errors").findValues("code"))
                .anySatisfy(node -> assertThat(node.asString()).isEqualTo(code));
    }

    private long count() {
        return jdbc.sql("SELECT COUNT(*) FROM evidence_item WHERE user_id=:u").param("u", OWNER)
                .query(Long.class).single();
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private long revision() {
        return jdbc.sql("SELECT confirmed_evidence_revision FROM workspace_state WHERE user_id=:u")
                .param("u", OWNER).query(Long.class).single();
    }

    @Test
    void evidenceRowsRequireSameOwnerProvenanceAndKnownValues() {
        otherCandidate();
        UUID ownerCv = insertCv(OWNER, UUID.randomUUID());

        UUID manual = UUID.randomUUID();
        insertEvidence(OWNER, manual, "skill", "SQL", "Wrote queries", "manual", "confirmed", null);
        assertThat(jdbc.sql("SELECT status FROM evidence_item WHERE user_id=:u AND id=:id")
                .param("u", OWNER).param("id", manual).query(String.class).single()).isEqualTo("confirmed");

        assertThatThrownBy(() -> insertEvidence(OTHER, UUID.randomUUID(), "skill", "X", "Y",
                "cv_import", "suggested", ownerCv))
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> insertEvidence(OWNER, UUID.randomUUID(), "hobby", "X", "Y",
                "manual", "confirmed", null))
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> insertEvidence(OWNER, UUID.randomUUID(), "skill", "X", "Y",
                "cv_import", "suggested", null))
                .isInstanceOf(DataAccessException.class);
    }

    private void otherCandidate() {
        jdbc.sql("INSERT INTO candidate (id) VALUES (:id) ON CONFLICT DO NOTHING").param("id", OTHER).update();
        jdbc.sql("INSERT INTO workspace_state (user_id, epoch) VALUES (:id, 7) ON CONFLICT DO NOTHING")
                .param("id", OTHER).update();
    }

    private UUID insertCv(UUID owner, UUID id) {
        jdbc.sql("""
                INSERT INTO cv_version (user_id, id, storage_epoch, file_key, file_name, content_type,
                                        extraction_state, extracted_text)
                VALUES (:owner, :id, 1, :key, 'cv.pdf', 'application/pdf', 'ready', 'synthetic text')
                """).param("owner", owner).param("id", id).param("key", UUID.randomUUID()).update();
        return id;
    }

    private void insertEvidence(UUID owner, UUID id, String kind, String title, String description,
                                String source, String status, UUID cvVersion) {
        jdbc.sql("""
                INSERT INTO evidence_item (user_id, id, kind, title, description, organization,
                                           start_date, end_date, source, cv_version_id, status)
                VALUES (:owner, :id, :kind, :title, :description, NULL, NULL, NULL, :source, :cv, :status)
                """).param("owner", owner).param("id", id).param("kind", kind).param("title", title)
                .param("description", description).param("source", source).param("cv", cvVersion)
                .param("status", status).update();
    }
}
