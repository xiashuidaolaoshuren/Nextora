package com.nextora.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static com.nextora.workspace.CvApiTest.send;

@Testcontainers
class CvLifecycleTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18");
    @TempDir Path root;

    @Test
    void startupReconcilesStagingAndOrphanFilesButKeepsCommittedBytes() throws Exception {
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        Path committed;
        Path staged;
        Path unreferenced;
        try (var app = start()) {
            var response = upload(client(app), pdf);
            assertThat(response.status()).isEqualTo(201);
            var jdbc = app.getBean(JdbcClient.class);
            var row = jdbc.sql("SELECT user_id,storage_epoch,file_key FROM cv_version WHERE id=:id")
                    .param("id", uploadedId(app, response)).query().singleRow();
            var dir = root.resolve("files").resolve(row.get("user_id").toString()).resolve(row.get("storage_epoch").toString());
            committed = dir.resolve(row.get("file_key") + ".cv");
            staged = Files.writeString(dir.resolve("upload-interrupted.part"), "staged");
            unreferenced = Files.write(dir.resolve(UUID.randomUUID() + ".cv"), pdf);
        }
        var spill = Files.createDirectories(root.resolve("scratch/cv-parse-interrupted")).resolve("result");
        Files.writeString(spill, "abandoned extracted text");
        var otherOwner = Files.createDirectories(root.resolve("files").resolve(UUID.randomUUID().toString()).resolve("0"));
        Path foreign = Files.write(otherOwner.resolve(UUID.randomUUID() + ".cv"), pdf);
        try (var ignored = start()) {
            assertThat(staged).doesNotExist();
            assertThat(unreferenced).doesNotExist();
            assertThat(spill.getParent()).doesNotExist();
            assertThat(foreign).exists();
            assertThat(Files.readAllBytes(committed)).isEqualTo(pdf);
        }
    }

    @Test
    void automaticallyResumesPendingDeletionAcrossTwoApplicationProcesses() throws Exception {
        byte[] pdf;
        try (var in = getClass().getResourceAsStream("/cv/synthetic.pdf")) { pdf = in.readAllBytes(); }
        UUID id;
        UUID application = UUID.randomUUID();
        Path original;
        try (var app = start()) {
            var client = client(app);
            id = uploadedId(app, upload(client, pdf));
            var jdbc = app.getBean(JdbcClient.class);
            var row = jdbc.sql("SELECT user_id,storage_epoch,file_key FROM cv_version WHERE id=:id").param("id", id).query().singleRow();
            UUID owner = (UUID) row.get("user_id");
            original = root.resolve("files").resolve(owner.toString()).resolve(row.get("storage_epoch").toString())
                    .resolve(row.get("file_key") + ".cv");
            UUID job = UUID.randomUUID();
            jdbc.sql("INSERT INTO job(user_id,id,status) VALUES(:u,:id,'manual')").param("u", owner).param("id", job).update();
            jdbc.sql("INSERT INTO application(user_id,id,job_id,submitted_cv_version_id) VALUES(:u,:id,:job,:cv)")
                    .param("u", owner).param("id", application).param("job", job).param("cv", id).update();
            jdbc.sql("ALTER TABLE cv_version ADD CONSTRAINT cv_interrupt_finalization CHECK (id <> '" + id + "' OR lifecycle <> 'deleted')").update();
            assertThat(confirmDeletion(app, id).status()).isEqualTo(202);
            assertThat(send(client.get().uri("/api/v1/cv-versions/{id}/content", id)).status()).isEqualTo(409);
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(8)).untilAsserted(() -> assertThat(original).doesNotExist());
            assertThat(status(jdbc, id)).isEqualTo("deletion_pending");
        }
        try (var connection = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var sql = connection.createStatement()) {
            sql.execute("ALTER TABLE cv_version DROP CONSTRAINT cv_interrupt_finalization");
        }
        try (var app = start()) {
            var jdbc = app.getBean(JdbcClient.class);
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(8)).untilAsserted(() -> assertThat(status(jdbc, id)).isEqualTo("deleted"));
            var client = client(app);
            var mapper = app.getBean(tools.jackson.databind.ObjectMapper.class);
            var detail = send(client.get().uri("/api/v1/cv-versions/{id}", id));
            assertThat(detail.status()).isEqualTo(200);
            assertThat(mapper.readTree(detail.body()).propertyNames()).containsExactlyInAnyOrder("id", "lifecycle", "deletedAt");
            assertThat(send(client.get().uri("/api/v1/cv-versions/{id}/content", id)).status()).isEqualTo(409);
            var attempt = send(client.get().uri("/api/v1/applications/{id}", application));
            assertThat(mapper.readTree(attempt.body()).get("submittedCvVersionId").asString()).isEqualTo(id.toString());
            assertThat(original).doesNotExist();
        }
    }

    private static String status(JdbcClient jdbc, UUID id) {
        return jdbc.sql("SELECT lifecycle FROM cv_version WHERE id=:id").param("id", id).query(String.class).single();
    }

    private static UUID uploadedId(ConfigurableApplicationContext app, CvApiTest.Response response) {
        assertThat(response.status()).isEqualTo(201);
        return UUID.fromString(app.getBean(tools.jackson.databind.ObjectMapper.class).readTree(response.body()).get("id").asString());
    }

    private static CvApiTest.Response confirmDeletion(ConfigurableApplicationContext app, UUID id) {
        var client = client(app);
        var json = app.getBean(tools.jackson.databind.ObjectMapper.class);
        var bootstrap = send(client.get().uri("/api/v1/confirmations/session").header("X-Nextora-Interaction", "browser"));
        var session = new CvApiTest.Interaction(bootstrap.headers().getFirst("Set-Cookie").split(";", 2)[0],
                json.readTree(bootstrap.body()).get("csrfToken").asString());
        UUID action = UUID.randomUUID();
        var grant = send(client.post().uri("/api/v1/confirmations").contentType(MediaType.APPLICATION_JSON)
                .header("Cookie", session.cookie()).header("X-CSRF-Token", session.csrf())
                .body("{\"purpose\":\"cv_delete\",\"actionId\":\"" + action + "\",\"resourceId\":\"" + id + "\",\"intent\":{}}"));
        assertThat(grant.status()).isEqualTo(200);
        return CvApiTest.delete(client, id, action, json.readTree(grant.body()).get("confirmationToken").asString(), session);
    }

    ConfigurableApplicationContext start(String... extra) {
        return new SpringApplicationBuilder(WorkspaceApplication.class).run(java.util.stream.Stream.concat(
                java.util.stream.Stream.of("--server.port=0", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--nextora.cv.root=" + root.resolve("files"), "--nextora.cv.scratch=" + root.resolve("scratch")),
                java.util.Arrays.stream(extra)).toArray(String[]::new));
    }

    private static RestClient client(ConfigurableApplicationContext app) {
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private static CvApiTest.Response upload(RestClient client, byte[] bytes) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return "test.pdf"; }
        });
        return send(client.post().uri("/api/v1/cv-versions").contentType(MediaType.MULTIPART_FORM_DATA).body(form));
    }
}
