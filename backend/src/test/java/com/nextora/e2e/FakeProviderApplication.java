package com.nextora.e2e;

import com.nextora.workspace.WorkspaceApplication;
import com.nextora.workspace.llm.TaskProvider;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs the real workspace backend with a disposable PostgreSQL and only the external model provider faked.
 * Test-only: it is compiled into the test classes and never packaged into the application jar or image.
 */
public final class FakeProviderApplication {

    // Synthetic suggestions in the suggest_evidence schema. They are returned only to the browser run.
    static final String SUGGESTIONS = """
            {"items":[
              {"kind":"skill","title":"Synthetic spreadsheet analysis","description":"Built sales dashboards for twelve stores.",
               "organization":null,"startDate":null,"endDate":null},
              {"kind":"project","title":"Synthetic store project","description":"Ran a weekly store-performance review.",
               "organization":null,"startDate":null,"endDate":null}
            ]}
            """;

    private FakeProviderApplication() {}

    public static void main(String[] args) throws Exception {
        PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:18");
        database.start();
        Path storage = Files.createTempDirectory("nextora-e2e-fake-provider");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.datasource.url", database.getJdbcUrl());
        properties.put("spring.datasource.username", database.getUsername());
        properties.put("spring.datasource.password", database.getPassword());
        // A non-blank key makes the model available in the UI. The fake provider answers every call instead.
        properties.put("ANTHROPIC_API_KEY", "fake-provider-only");
        properties.put("nextora.cv.root", storage.resolve("files").toString());
        properties.put("nextora.cv.scratch", storage.resolve("scratch").toString());
        properties.put("server.port", "8090");

        new SpringApplicationBuilder(WorkspaceApplication.class)
                .sources(FakeProviderConfig.class)
                .properties(properties)
                .run(args);
    }

    @Configuration(proxyBeanMethods = false)
    static class FakeProviderConfig {
        @Bean
        @Primary
        TaskProvider fakeTaskProvider() {
            return (purpose, input, timeout) -> new TaskProvider.ProviderReply(
                    "suggest_evidence".equals(purpose) ? SUGGESTIONS : "{}", 5, 6);
        }
    }
}
