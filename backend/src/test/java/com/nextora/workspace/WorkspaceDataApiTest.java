package com.nextora.workspace;

import com.nextora.workspace.common.CurrentUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "ANTHROPIC_API_KEY=", "ANTHROPIC_MODEL=claude-opus-5-5", "NEXTORA_LLM_PROVIDER=anthropic",
        "nextora.workspace.purge-scheduler=false"})
class WorkspaceDataApiTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    JdbcClient jdbc;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void workspaceDeletionGrantIsIssuedForTheCurrentGenerationOnly() throws Exception {
        String cookie = interaction();
        String csrf = csrf(cookie);
        UUID actionId = UUID.randomUUID();
        String generation = deletionStatus().get("generation").asString();
        ResponseEntity<String> issued = issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + actionId
                        + "\",\"intent\":{\"generation\":\"" + generation + "\"}}");
        assertThat(issued.getStatusCode().value()).isEqualTo(200);
        assertThat(json.readTree(issued.getBody()).get("confirmationToken").asString()).isNotBlank();

        assertThat(issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + UUID.randomUUID()
                        + "\",\"resourceId\":\"" + UUID.randomUUID() + "\",\"intent\":{\"generation\":\""
                        + generation + "\"}}")
                .getStatusCode().value()).isEqualTo(400);
        assertThat(issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + UUID.randomUUID()
                        + "\",\"intent\":{\"generation\":\"" + generation + "\",\"extra\":true}}")
                .getStatusCode().value()).isEqualTo(400);
        assertThat(issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + UUID.randomUUID()
                        + "\",\"intent\":{}}")
                .getStatusCode().value()).isEqualTo(400);
        for (String malformed : java.util.List.of("x1", "1x", "01", "12345678901234567890", "-1")) {
            assertThat(issueRaw(cookie, csrf,
                    "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + UUID.randomUUID()
                            + "\",\"intent\":{\"generation\":\"" + malformed + "\"}}")
                    .getStatusCode().value()).as(malformed).isEqualTo(400);
        }

        String staleGeneration = Long.toString(Long.parseLong(generation) - 1);
        ResponseEntity<String> stale = issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + UUID.randomUUID()
                        + "\",\"intent\":{\"generation\":\"" + staleGeneration + "\"}}");
        assertThat(stale.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(stale.getBody()).get("code").asString()).isEqualTo("WORKSPACE_CHANGED");
    }

    private String interaction() {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getHeaders().getFirst(org.springframework.http.HttpHeaders.SET_COOKIE).split(";")[0];
    }

    private String csrf(String cookie) throws Exception {
        var response = client().get().uri("/api/v1/confirmations/session")
                .header(org.springframework.http.HttpHeaders.COOKIE, cookie)
                .header("X-Nextora-Interaction", "browser").retrieve().toEntity(String.class);
        return json.readTree(response.getBody()).get("csrfToken").asString();
    }

    private ResponseEntity<String> issueRaw(String cookie, String csrf, String body) {
        try {
            return client().post().uri("/api/v1/confirmations")
                    .header(org.springframework.http.HttpHeaders.COOKIE, cookie)
                    .header("X-CSRF-Token", csrf)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(body).retrieve().toEntity(String.class);
        } catch (org.springframework.web.client.RestClientResponseException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getResponseBodyAsString());
        }
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.nextora.workspace.common.approval.ConfirmationStore grants;

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path temp;

    @org.junit.jupiter.api.io.TempDir
    static java.nio.file.Path storage;

    @org.springframework.test.context.DynamicPropertySource
    static void storagePaths(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("nextora.cv.root", () -> storage.resolve("files").toString());
        registry.add("nextora.cv.scratch", () -> storage.resolve("scratch").toString());
    }

    @Test
    void exportIncludesAvailableCvBytesAndTextButRedactsPendingDeletedAndClosedEvidence() throws Exception {
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        UUID active = uploadPdf(pdf, "active.pdf");
        UUID archived = uploadPdf(pdf, "archived.pdf");
        ResponseEntity<String> archiveResponse = client().patch().uri("/api/v1/cv-versions/{id}", archived)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("{\"archived\":true}").retrieve().toEntity(String.class);
        assertThat(archiveResponse.getStatusCode().value()).isEqualTo(200);
        UUID owner = currentUser.userId();
        UUID pending = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        long epoch = jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:u").param("u", owner)
                .query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO cv_version
                            (user_id,id,lifecycle,file_name,content_type,file_key,storage_epoch,extraction_state,
                             extracted_text,is_default)
                        VALUES (:u,:id,'deletion_pending','PENDING-SECRET.pdf','application/pdf',:key,:epoch,'ready',
                            'PENDING TEXT SECRET',FALSE)
                        """).param("u", owner).param("id", pending).param("key", UUID.randomUUID())
                .param("epoch", epoch).update();
        jdbc.sql("""
                        INSERT INTO cv_version(user_id,id,lifecycle,is_default,deleted_at,created_at,updated_at)
                        VALUES (:u,:id,'deleted',NULL,NOW(),NULL,NULL)
                        """).param("u", owner).param("id", deleted).update();
        jdbc.sql("""
                        INSERT INTO evidence_item
                            (user_id,id,kind,title,description,source,cv_version_id,status,source_closed)
                        VALUES (:u,:id,'skill','Closed claim','CLOSED SOURCE HIDDEN','cv_import',:cv,'suggested',TRUE)
                        """).param("u", owner).param("id", UUID.randomUUID()).param("cv", active).update();

        ResponseEntity<byte[]> response = client().get().uri("/api/v1/workspace/export")
                .retrieve().toEntity(byte[].class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var entries = zipEntries(response.getBody());
        assertThat(entries).containsKeys("cvs/" + active + ".pdf", "cvs/" + archived + ".pdf");
        assertThat(entries.get("cvs/" + active + ".pdf")).isEqualTo(pdf);
        assertThat(entries.get("cvs/" + archived + ".pdf")).isEqualTo(pdf);
        assertThat(entries).doesNotContainKeys("cvs/" + pending + ".pdf", "cvs/" + deleted + ".pdf");
        JsonNode manifest = json.readTree(entries.get("manifest.json"));
        assertThat(manifest.get("cvFiles").propertyNames())
                .containsExactlyInAnyOrder(active.toString(), archived.toString());
        assertThat(manifest.get("cvFiles").get(active.toString()).asString()).isEqualTo("cvs/" + active + ".pdf");
        JsonNode versions = json.readTree(entries.get("cv-versions.json"));
        JsonNode activeView = null;
        for (JsonNode version : versions) {
            if (active.toString().equals(version.get("id").asString())) activeView = version;
            if (pending.toString().equals(version.get("id").asString())) {
                assertThat(version.propertyNames()).containsExactlyInAnyOrder("id", "lifecycle");
                assertThat(version.get("lifecycle").asString()).isEqualTo("deletion_pending");
            }
            if (deleted.toString().equals(version.get("id").asString())) {
                assertThat(version.propertyNames()).containsExactlyInAnyOrder("id", "lifecycle", "deletedAt");
            }
        }
        assertThat(activeView).isNotNull();
        assertThat(activeView.get("lifecycle").asString()).isEqualTo("active");
        assertThat(activeView.get("fileEntry").asString()).isEqualTo("cvs/" + active + ".pdf");
        assertThat(activeView.get("extractedText").asString()).contains("Synthetic applicant");
        String allJson = new String(entries.get("cv-versions.json"), java.nio.charset.StandardCharsets.UTF_8)
                + new String(entries.get("evidence.json"), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(allJson).doesNotContain("PENDING-SECRET", "PENDING TEXT SECRET", "CLOSED SOURCE HIDDEN");
        assertThat(json.readTree(entries.get("evidence.json"))).isEmpty();
    }

    private UUID uploadPdf(byte[] pdf, String filename) throws Exception {
        var form = new org.springframework.util.LinkedMultiValueMap<String, Object>();
        form.add("file", new org.springframework.core.io.ByteArrayResource(pdf) {
            @Override public String getFilename() { return filename; }
        });
        ResponseEntity<String> response = client().post().uri("/api/v1/cv-versions")
                .contentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA)
                .body(form).retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString(json.readTree(response.getBody()).get("id").asString());
    }

    @org.junit.jupiter.api.BeforeEach
    void cleanOwnedRows() {
        UUID owner = currentUser.userId();
        for (String table : java.util.List.of("evidence_fit_attempt", "application", "evidence_item",
                "cv_version", "job", "llm_action", "candidate_profile")) {
            jdbc.sql("DELETE FROM " + table + " WHERE user_id=:owner").param("owner", owner).update();
        }
        jdbc.sql("UPDATE workspace_state SET purge_pending=FALSE WHERE user_id=:owner")
                .param("owner", owner).update();
    }

    @Autowired
    com.nextora.workspace.workspace.WorkspaceExportService exportService;

    @Test
    void exportIncludesEvidenceVisibleFitLocalChecksAndSafeCallMetadataFromOneSnapshot() throws Exception {
        assertThat(client().patch().uri("/api/v1/profile")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("{\"preferredDistricts\":[\"Central\"]}")
                .retrieve().toEntity(String.class).getStatusCode().value()).isEqualTo(200);
        JsonNode created = json.readTree(client().post().uri("/api/v1/jobs")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("{\"rawText\":\"Toolsmith role\",\"fields\":{\"title\":\"Toolsmith\",\"district\":\"Central\"},"
                        + "\"requirements\":[{\"text\":\"Java\",\"priority\":\"must_have\"}]}")
                .retrieve().toEntity(String.class).getBody());
        JsonNode job = created.get("job");
        UUID jobId = UUID.fromString(job.get("id").asString());
        UUID requirementId = UUID.fromString(job.get("requirements").get(0).get("id").asString());
        JsonNode evidence = json.readTree(client().post().uri("/api/v1/evidence")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("{\"kind\":\"skill\",\"title\":\"Java\",\"description\":\"Built Java services\"}")
                .retrieve().toEntity(String.class).getBody());
        UUID owner = currentUser.userId();
        long jobRev = jdbc.sql("SELECT requirements_revision FROM job WHERE user_id=:u AND id=:id")
                .param("u", owner).param("id", jobId).query(Long.class).single();
        long evidenceRev = jdbc.sql("SELECT confirmed_evidence_revision FROM workspace_state WHERE user_id=:u")
                .param("u", owner).query(Long.class).single();
        UUID evidenceId = UUID.fromString(evidence.get("id").asString());
        seedFitHistory(owner, jobId, requirementId, evidenceId, jobRev, evidenceRev);
        long beforeCalls = jdbc.sql("SELECT COUNT(*) FROM llm_call_log WHERE user_id=:u")
                .param("u", owner).query(Long.class).single();

        var prepared = exportService.prepare();
        var preparedEntries = new java.util.HashMap<String, byte[]>();
        for (var entry : prepared.entries()) preparedEntries.put(entry.name(), entry.bytes());
        try {
            jdbc.sql("UPDATE job SET title='Edited after snapshot' WHERE user_id=:u AND id=:id")
                    .param("u", owner).param("id", jobId).update();
            jdbc.sql("UPDATE candidate_profile SET visa_status='Edited after snapshot' WHERE user_id=:u")
                    .param("u", owner).update();
            assertThat(json.readTree(preparedEntries.get("jobs.json")).get(0).get("title").asString())
                    .isEqualTo("Toolsmith");
            assertThat(json.readTree(preparedEntries.get("profile.json")).get("visaStatus").isNull()).isTrue();
        } finally {
            prepared.cvSnapshot().close();
        }
        ResponseEntity<byte[]> response = client().get().uri("/api/v1/workspace/export")
                .retrieve().toEntity(byte[].class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var entries = zipEntries(response.getBody());
        {
            JsonNode evidenceOut = json.readTree(entries.get("evidence.json"));
            assertThat(evidenceOut).hasSize(1);
            assertThat(evidenceOut.get(0).get("id").asString()).isEqualTo(evidence.get("id").asString());
            assertThat(evidenceOut.get(0).get("status").asString()).isEqualTo("confirmed");
            JsonNode match = json.readTree(entries.get("matches.json")).get(0);
            assertThat(match.get("jobId").asString()).isEqualTo(jobId.toString());
            boolean districtMatch = false;
            for (JsonNode preference : match.get("preferences")) {
                if ("district".equals(preference.get("dimension").asString())) {
                    assertThat(preference.get("status").asString()).isEqualTo("match");
                    assertThat(preference.get("reasonCode").asString()).isEqualTo("PREFERENCE_MATCH");
                    districtMatch = true;
                }
            }
            assertThat(districtMatch).isTrue();
            JsonNode fit = match.get("fit");
            assertThat(fit.get("state").asString()).isEqualTo("unable_to_assess");
            assertThat(fit.get("previous").get("mappings")).hasSize(1);
            assertThat(fit.get("previous").get("mappings").get(0).get("note").asString())
                    .isEqualTo("Visible direct support.");
            JsonNode calls = json.readTree(entries.get("model-calls.json"));
            assertThat(calls).hasSize((int) beforeCalls);
            for (JsonNode call : calls) {
                assertThat(call.get("provider").asString()).isNotBlank();
                assertThat(call.has("reply")).isFalse();
                assertThat(call.has("request")).isFalse();
            }
            assertThat(new String(entries.get("matches.json"), java.nio.charset.StandardCharsets.UTF_8))
                    .doesNotContain("HIDDEN mapping must not export");
        }
    }

    private void seedFitHistory(
            UUID owner, UUID jobId, UUID requirementId, UUID evidenceId, long jobRev, long evidenceRev) {
        for (int ordinal = 1; ordinal <= 3; ordinal++) {
            UUID actionRow = UUID.randomUUID();
            UUID actionId = UUID.randomUUID();
            String disposition = ordinal == 3 ? "failed" : "completed";
            jdbc.sql("""
                            INSERT INTO llm_action
                                (id,user_id,purpose,action_id,target_id,epoch,intent_fingerprint,disposition)
                            VALUES (:row,:owner,'map_requirements',:action,:job,1,'fixture',:disposition)
                            """).param("row", actionRow).param("owner", owner).param("action", actionId)
                    .param("job", jobId).param("disposition", disposition).update();
            UUID call = null;
            if (ordinal < 3) {
                call = UUID.randomUUID();
                jdbc.sql("""
                                INSERT INTO llm_call_log
                                    (id,user_id,llm_action_id,attempt_ordinal,purpose,provider,model,
                                     prompt_template_version,latency_ms,outcome)
                                VALUES (:id,:owner,:row,1,'map_requirements','Anthropic','claude-opus-5-5','v1',5,'completed')
                                """).param("id", call).param("owner", owner).param("row", actionRow).update();
            }
            boolean usable = ordinal == 1;
            String mappings = ordinal == 2
                    ? "[{\"requirementId\":\"" + requirementId + "\",\"support\":\"none\",\"evidenceIds\":[],"
                            + "\"note\":\"HIDDEN mapping must not export\"}]"
                    : "[{\"requirementId\":\"" + requirementId + "\",\"support\":\"direct\","
                            + "\"evidenceIds\":[\"" + evidenceId + "\"],\"note\":\"Visible direct support.\"}]";
            jdbc.sql("""
                            INSERT INTO evidence_fit_attempt
                                (user_id,job_id,refresh_sequence,action_id,job_requirements_revision,
                                 confirmed_evidence_revision,admitted_at,published_at,input_hash,model_call_id,
                                 usable,mappings)
                            VALUES (:owner,:job,:seq,:action,:jobRev,:evRev,NOW(),
                                CASE WHEN :published THEN NOW() ELSE NULL END,'hash',:call,:usable,
                                CASE WHEN :published THEN CAST(:mappings AS jsonb) ELSE NULL END)
                            """).param("owner", owner).param("job", jobId).param("seq", ordinal)
                    .param("action", actionId).param("jobRev", jobRev).param("evRev", evidenceRev)
                    .param("published", ordinal < 3).param("call", call).param("usable", usable)
                    .param("mappings", mappings).update();
        }
    }

    @Test
    void exportPreservesOriginalMixedLanguageJobAndLinkedApplicationHistory() throws Exception {
        String raw = "Title: 軟件工程師\r\nHiring Company: Example HK\r\nRequirements:\n- Java\n- 廣東話";
        String jobBody = "{\"rawText\":" + json.writeValueAsString(raw)
                + ",\"fields\":{\"title\":\"軟件工程師\",\"hiringCompany\":\"Example HK\"},"
                + "\"requirements\":[{\"text\":\"Java\",\"priority\":\"must_have\"}]}";
        JsonNode created = json.readTree(getClient().post().uri("/api/v1/jobs")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(jobBody)
                .retrieve().toEntity(String.class).getBody());
        String appBody = "{\"jobId\":\"" + created.get("job").get("id").asString()
                + "\",\"notes\":\"First attempt\",\"deadline\":\"2027-01-15\"}";
        JsonNode application = json.readTree(getClient().post().uri("/api/v1/applications")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(appBody)
                .retrieve().toEntity(String.class).getBody());
        String statusBody = "{\"actionId\":\"" + UUID.randomUUID()
                + "\",\"expectedStatusRevision\":0,\"toStatus\":\"preparing\",\"note\":\"Started preparing\"}";
        assertThat(getClient().post().uri("/api/v1/applications/{id}/status-actions", application.get("id").asString())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(statusBody)
                .retrieve().toEntity(String.class).getStatusCode().value()).isEqualTo(200);

        ResponseEntity<byte[]> response = getClient().get().uri("/api/v1/workspace/export")
                .retrieve().toEntity(byte[].class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var entries = zipEntries(response.getBody());
        JsonNode jobs = json.readTree(entries.get("jobs.json"));
        assertThat(jobs).hasSize(1);
        assertThat(jobs.get(0).get("rawText").asString()).isEqualTo(raw);
        assertThat(jobs.get(0).get("title").asString()).isEqualTo("軟件工程師");
        assertThat(jobs.get(0).get("requirements")).hasSize(1);
        JsonNode applications = json.readTree(entries.get("applications.json"));
        assertThat(applications).hasSize(1);
        assertThat(applications.get(0).get("jobId").asString()).isEqualTo(created.get("job").get("id").asString());
        assertThat(applications.get(0).get("notes").asString()).isEqualTo("First attempt");
        JsonNode histories = json.readTree(entries.get("application-events.json"));
        assertThat(histories).hasSize(1);
        assertThat(histories.get(0).get("applicationId").asString()).isEqualTo(application.get("id").asString());
        assertThat(histories.get(0).get("events")).hasSize(1);
        JsonNode event = histories.get(0).get("events").get(0);
        assertThat(event.get("fromStatus").asString()).isEqualTo("saved");
        assertThat(event.get("toStatus").asString()).isEqualTo("preparing");
        JsonNode manifest = json.readTree(entries.get("manifest.json"));
        assertThat(manifest.get("formatVersion").asInt()).isEqualTo(1);
        assertThat(manifest.get("exportedAt").isString()).isTrue();
        assertThat(entries.get("jobs.json").length).isLessThan(200_000);
    }

    private RestClient getClient() {
        return client();
    }

    @Test
    void publishedContractDescribesWorkspaceDataOperationsAndApproval() throws Exception {
        String source = client().get().uri("/api/v1/openapi.yaml").retrieve().toEntity(String.class).getBody();
        JsonNode contract = json.valueToTree(new org.yaml.snakeyaml.Yaml().load(source));
        JsonNode paths = contract.get("paths");
        assertThat(paths.get("/workspace/export").get("get").get("operationId").asString())
                .isEqualTo("exportWorkspace");
        assertThat(paths.get("/workspace/export").get("get").get("responses").get("200")
                .get("content").get("application/zip").get("schema").get("format").asString()).isEqualTo("binary");
        assertThat(paths.get("/workspace/delete-all").get("post").get("operationId").asString())
                .isEqualTo("deleteWorkspaceData");
        JsonNode confirmation = contract.get("components").get("schemas").get("ConfirmationRequest");
        assertThat(confirmation.get("oneOf")).hasSize(3);
        assertThat(contract.get("components").get("schemas").get("RecordedConfirmationRequest")
                .get("properties").get("purpose").get("enum").values().toString()).contains("cv_delete");
        String pattern = contract.path("components").path("schemas")
                .path("WorkspaceDeletionConfirmationRequest").path("properties").path("intent")
                .path("properties").path("generation").path("pattern").asString();
        java.util.regex.Pattern schemaPattern = java.util.regex.Pattern.compile(pattern);
        for (String valid : java.util.List.of("0", "1", "42", "9223372036854775807")) {
            assertThat(schemaPattern.matcher(valid).find()).as(valid).isTrue();
        }
        for (String invalid : java.util.List.of("x1", "1x", "01", "12345678901234567890", "-1")) {
            assertThat(schemaPattern.matcher(invalid).find()).as(invalid).isFalse();
        }
    }

    @Test
    void emptyWorkspaceExportsAValidVersionedZipWithNoRestorePromise() throws Exception {
        ResponseEntity<byte[]> response = client().get().uri("/api/v1/workspace/export")
                .retrieve().toEntity(byte[].class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo("application/zip");
        assertThat(response.getHeaders().getContentDisposition().isAttachment()).isTrue();
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("nextora-workspace-v1.zip");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        var entries = zipEntries(response.getBody());
        assertThat(entries.keySet()).containsExactly("manifest.json", "profile.json", "jobs.json",
                "applications.json", "application-events.json", "evidence.json", "matches.json",
                "cv-versions.json", "model-calls.json");
        JsonNode manifest = json.readTree(entries.get("manifest.json"));
        assertThat(manifest.get("formatVersion").asInt()).isEqualTo(1);
        assertThat(manifest.get("resources")).hasSize(8);
        assertThat(manifest.get("cvFiles").isEmpty()).isTrue();
        assertThat(json.readTree(entries.get("profile.json")).isObject()).isTrue();
        for (String name : java.util.List.of("jobs.json", "applications.json", "application-events.json",
                "evidence.json", "matches.json", "cv-versions.json", "model-calls.json")) {
            JsonNode value = json.readTree(entries.get(name));
            assertThat(value.isArray()).as(name).isTrue();
            assertThat(value).as(name).isEmpty();
        }
    }

    private java.util.Map<String, byte[]> zipEntries(byte[] archive) throws Exception {
        java.nio.file.Path file = temp.resolve("export-" + UUID.randomUUID() + ".zip");
        java.nio.file.Files.write(file, archive);
        var entries = new java.util.LinkedHashMap<String, byte[]>();
        try (var zip = new java.util.zip.ZipFile(file.toFile())) {
            var enumeration = zip.entries();
            while (enumeration.hasMoreElements()) {
                var entry = enumeration.nextElement();
                try (var in = zip.getInputStream(entry)) {
                    entries.put(entry.getName(), in.readAllBytes());
                }
            }
        }
        return entries;
    }

    @Test
    void grantIssuanceHoldsTheOwnerLockUntilTheGrantIsStored() throws Exception {
        String cookie = interaction();
        String csrf = csrf(cookie);
        long generation = Long.parseLong(deletionStatus().get("generation").asString());
        UUID actionId = UUID.randomUUID();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            entered.countDown();
            if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new AssertionError("grant insertion was not released");
            }
            return call.callRealMethod();
        }).when(grants).issue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.nullable(Long.class),
                org.mockito.ArgumentMatchers.any());
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var issued = pool.submit(() -> issueWorkspace(cookie, csrf, actionId, generation));
            try {
                assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                boolean lockHeld;
                try (var connection = java.sql.DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                     var query = connection.prepareStatement(
                             "SELECT epoch FROM workspace_state WHERE user_id = ? FOR UPDATE NOWAIT")) {
                    connection.setAutoCommit(false);
                    query.setObject(1, currentUser.userId());
                    try (var rows = query.executeQuery()) {
                        rows.next();
                        lockHeld = false;
                    } catch (java.sql.SQLException e) {
                        lockHeld = "55P03".equals(e.getSQLState());
                    } finally {
                        connection.rollback();
                    }
                }
                assertThat(lockHeld).isTrue();
            } finally {
                release.countDown();
            }
            String token = issued.get(15, java.util.concurrent.TimeUnit.SECONDS);
            ResponseEntity<String> accepted = deleteRaw(cookie, actionId, token);
            assertThat(accepted.getStatusCode().value()).isEqualTo(202);
            assertThat(grants.peek(token, currentUser.userId(), sessionId(cookie),
                    "workspace_delete_all", currentUser.userId(), actionId)).isEmpty();
            ResponseEntity<String> pendingIssue = issueWorkspaceRaw(cookie, csrf, generation + 1);
            assertThat(pendingIssue.getStatusCode().value()).isEqualTo(409);
            assertThat(json.readTree(pendingIssue.getBody()).get("code").asString())
                    .isEqualTo("WORKSPACE_DELETION_PENDING");
        } finally {
            release.countDown();
            pool.shutdownNow();
            org.mockito.Mockito.reset(grants);
            restoreReady(generation);
        }
    }

    @Test
    void approvedDeletionClosesTheGateAndSpendsOnlyItsOwnGrant() throws Exception {
        String cookie = interaction();
        String csrf = csrf(cookie);
        JsonNode before = deletionStatus();
        long oldGeneration = Long.parseLong(before.get("generation").asString());
        ResponseEntity<String> statusBefore = getRaw("/api/v1/workspace/delete-all");
        assertThat(statusBefore.getStatusCode().value()).isEqualTo(200);
        UUID actionId = UUID.randomUUID();
        String token = issueWorkspace(cookie, csrf, actionId, oldGeneration);

        ResponseEntity<String> wrong = deleteRaw(cookie, UUID.randomUUID(), "bad-token");
        assertThat(wrong.getStatusCode().value()).isEqualTo(409);
        assertThat(json.readTree(wrong.getBody()).get("code").asString()).isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(deletionStatus().get("state").asString()).isEqualTo("ready");
        assertThat(jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:owner")
                .param("owner", currentUser.userId()).query(Long.class).single()).isEqualTo(oldGeneration);

        try {
            jdbc.sql("ALTER TABLE workspace_state ADD CONSTRAINT t12b_force_failure CHECK (epoch <> "
                    + (oldGeneration + 1) + ")").update();
            ResponseEntity<String> failed = deleteRaw(cookie, actionId, token);
            assertThat(failed.getStatusCode().is2xxSuccessful()).isFalse();
            assertThat(deletionStatus().get("state").asString()).isEqualTo("ready");
        } finally {
            jdbc.sql("ALTER TABLE workspace_state DROP CONSTRAINT IF EXISTS t12b_force_failure").update();
        }

        try {
            ResponseEntity<String> accepted = deleteRaw(cookie, actionId, token);
            assertThat(accepted.getStatusCode().value()).isEqualTo(202);
            assertThat(accepted.getHeaders().getCacheControl()).contains("no-store");
            JsonNode body = json.readTree(accepted.getBody());
            assertThat(body.get("state").asString()).isEqualTo("pending");
            assertThat(body.get("generation").asString()).isEqualTo(Long.toString(oldGeneration + 1));
            assertThat(deletionStatus().get("state").asString()).isEqualTo("pending");
            assertThat(grants.peek(token, currentUser.userId(), sessionId(cookie),
                    "workspace_delete_all", currentUser.userId(), actionId)).isEmpty();

            ResponseEntity<String> again = deleteRaw(cookie, UUID.randomUUID(), token);
            assertThat(again.getStatusCode().value()).isEqualTo(409);
            assertThat(json.readTree(again.getBody()).get("code").asString())
                    .isEqualTo("WORKSPACE_DELETION_PENDING");
        } finally {
            restoreReady(oldGeneration);
        }
    }

    @Test
    void concurrentApprovedDeletionRequestsAdvanceOnce() throws Exception {
        String cookie = interaction();
        String csrf = csrf(cookie);
        long oldGeneration = Long.parseLong(deletionStatus().get("generation").asString());
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String firstToken = issueWorkspace(cookie, csrf, first, oldGeneration);
        String secondToken = issueWorkspace(cookie, csrf, second, oldGeneration);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var one = pool.submit(() -> {
                start.await();
                return deleteRaw(cookie, first, firstToken);
            });
            var two = pool.submit(() -> {
                start.await();
                return deleteRaw(cookie, second, secondToken);
            });
            start.countDown();
            var responses = java.util.List.of(one.get(20, java.util.concurrent.TimeUnit.SECONDS),
                    two.get(20, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(responses.stream().map(r -> r.getStatusCode().value()).toList())
                    .containsExactlyInAnyOrder(202, 409);
            ResponseEntity<String> rejected = responses.stream()
                    .filter(r -> r.getStatusCode().value() == 409).findFirst().orElseThrow();
            assertThat(json.readTree(rejected.getBody()).get("code").asString())
                    .isEqualTo("WORKSPACE_DELETION_PENDING");
            assertThat(jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:owner")
                    .param("owner", currentUser.userId()).query(Long.class).single())
                    .isEqualTo(oldGeneration + 1);
        } finally {
            pool.shutdownNow();
            restoreReady(oldGeneration);
        }
    }

    private void restoreReady(long generation) {
        jdbc.sql("UPDATE workspace_state SET epoch=:generation, purge_pending=FALSE WHERE user_id=:owner")
                .param("generation", generation).param("owner", currentUser.userId()).update();
    }

    private JsonNode deletionStatus() throws Exception {
        ResponseEntity<String> response = getRaw("/api/v1/workspace/delete-all");
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return json.readTree(response.getBody());
    }

    private ResponseEntity<String> getRaw(String uri) {
        try {
            return client().get().uri(uri).retrieve().toEntity(String.class);
        } catch (org.springframework.web.client.RestClientResponseException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getResponseBodyAsString());
        }
    }

    private String sessionId(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1);
    }

    private String issueWorkspace(String cookie, String csrf, UUID actionId, long generation) throws Exception {
        ResponseEntity<String> response = issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + actionId
                        + "\",\"intent\":{\"generation\":\"" + generation + "\"}}");
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return json.readTree(response.getBody()).get("confirmationToken").asString();
    }

    private ResponseEntity<String> deleteRaw(String cookie, UUID actionId, String token) {
        try {
            return client().post().uri("/api/v1/workspace/delete-all")
                    .header(org.springframework.http.HttpHeaders.COOKIE, cookie)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body("{\"actionId\":\"" + actionId + "\",\"confirmationToken\":\""
                            + token + "\"}")
                    .retrieve().toEntity(String.class);
        } catch (org.springframework.web.client.RestClientResponseException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getResponseBodyAsString());
        }
    }

    @Test
    void pendingDeletionClosesOwnedReadsAndGrantsButKeepsStatusAvailable() throws Exception {
        String cookie = interaction();
        String csrf = csrf(cookie);
        long generation = Long.parseLong(deletionStatus().get("generation").asString());
        jdbc.sql("UPDATE workspace_state SET purge_pending=TRUE WHERE user_id=:owner")
                .param("owner", currentUser.userId()).update();
        try {
            for (String uri : java.util.List.of("/api/v1/profile", "/api/v1/jobs", "/api/v1/applications",
                    "/api/v1/cv-versions", "/api/v1/evidence", "/api/v1/workspace/export")) {
                ResponseEntity<String> response = getRaw(uri);
                assertThat(response.getStatusCode().value()).as(uri).isEqualTo(409);
                assertThat(json.readTree(response.getBody()).get("code").asString())
                        .as(uri).isEqualTo("WORKSPACE_DELETION_PENDING");
            }
            assertThat(issueWorkspaceRaw(cookie, csrf, generation).getStatusCode().value()).isEqualTo(409);
            assertThat(issueWorkspaceRaw(cookie, csrf, generation).getBody()).contains("WORKSPACE_DELETION_PENDING");
            assertThat(getRaw("/api/v1/workspace").getStatusCode().value()).isEqualTo(200);
            assertThat(getRaw("/api/v1/openapi.yaml").getStatusCode().value()).isEqualTo(200);
            JsonNode status = deletionStatus();
            assertThat(status.get("state").asString()).isEqualTo("pending");
            assertThat(status.get("generation").asString()).isEqualTo(Long.toString(generation));
        } finally {
            jdbc.sql("UPDATE workspace_state SET purge_pending=FALSE WHERE user_id=:owner")
                    .param("owner", currentUser.userId()).update();
        }
    }

    @Test
    void delayedRequestCannotWriteIntoAResetWorkspace() throws Exception {
        long oldGeneration = Long.parseLong(deletionStatus().get("generation").asString());
        jakarta.servlet.Filter filter = applicationContext.getBean("workspaceGenerationFilter",
                jakarta.servlet.Filter.class);
        var request = new org.springframework.mock.web.MockHttpServletRequest(
                "GET", "/api/v1/profile");
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        var rejected = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        try {
            filter.doFilter(request, response, (req, res) -> {
                jdbc.sql("UPDATE workspace_state SET epoch=epoch+1 WHERE user_id=:owner")
                        .param("owner", currentUser.userId()).update();
                try {
                    applicationContext.getBean(com.nextora.workspace.profile.ProfileService.class).get();
                } catch (Throwable e) {
                    rejected.set(e);
                }
            });
            assertThat(rejected.get()).isInstanceOf(com.nextora.workspace.common.api.ConflictException.class);
            assertThat(((com.nextora.workspace.common.api.ConflictException) rejected.get()).code())
                    .isEqualTo("WORKSPACE_CHANGED");
        } finally {
            jdbc.sql("UPDATE workspace_state SET epoch=:generation WHERE user_id=:owner")
                    .param("generation", oldGeneration).param("owner", currentUser.userId()).update();
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.context.ApplicationContext applicationContext;

    private ResponseEntity<String> issueWorkspaceRaw(String cookie, String csrf, long generation) {
        return issueRaw(cookie, csrf,
                "{\"purpose\":\"workspace_delete_all\",\"actionId\":\"" + UUID.randomUUID()
                        + "\",\"intent\":{\"generation\":\"" + generation + "\"}}");
    }

    @Test
    void deletionStatusReportsReadyWithTheExistingGeneration() throws Exception {
        ResponseEntity<String> response = client().get()
                .uri("/api/v1/workspace/delete-all")
                .retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        JsonNode body = json.readTree(response.getBody());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("state", "generation");
        assertThat(body.get("state").asString()).isEqualTo("ready");
        long epoch = jdbc.sql("SELECT epoch FROM workspace_state WHERE user_id=:owner")
                .param("owner", currentUser.userId()).query(Long.class).single();
        assertThat(body.get("generation").asString()).isEqualTo(Long.toString(epoch));
    }
}
