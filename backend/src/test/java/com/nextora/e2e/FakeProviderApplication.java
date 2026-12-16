package com.nextora.e2e;

import com.nextora.workspace.WorkspaceApplication;
import com.nextora.workspace.common.approval.ProviderDisclosure;
import com.nextora.workspace.llm.TaskProvider;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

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
        properties.put("nextora.cv.root", storage.resolve("files").toString());
        properties.put("nextora.cv.scratch", storage.resolve("scratch").toString());
        properties.put("server.port", "8090");
        // Command-line arguments outrank inherited environment variables. A non-blank fake key makes the model
        // available in the UI; the fake provider answers every call instead.
        // NEXTORA_E2E_PROVIDER picks which provider the run selects: anthropic (default) or deepseek.
        boolean deepSeek = "deepseek".equals(System.getenv("NEXTORA_E2E_PROVIDER"));
        var arguments = new java.util.ArrayList<>(java.util.List.of(args));
        if (deepSeek) {
            arguments.add("--NEXTORA_LLM_PROVIDER=deepseek");
            arguments.add("--DEEPSEEK_API_KEY=fake-provider-only");
            arguments.add("--DEEPSEEK_MODEL=deepseek-v4-pro");
        } else {
            arguments.add("--ANTHROPIC_API_KEY=fake-provider-only");
            arguments.add("--ANTHROPIC_MODEL=" + ProviderDisclosure.DEFAULT_MODEL);
        }

        var application = new SpringApplicationBuilder(WorkspaceApplication.class)
                .sources(FakeProviderConfig.class)
                .properties(properties);
        if (deepSeek) {
            application.sources(com.nextora.workspace.llm.FakeDeepSeekSelection.class);
        }
        application.run(arguments.toArray(String[]::new));
    }

    @Configuration(proxyBeanMethods = false)
    static class FakeProviderConfig {
        @Bean
        AtomicInteger fakeProviderCalls() {
            return new AtomicInteger();
        }

        @Bean
        @Primary
        TaskProvider fakeTaskProvider(AtomicInteger calls) {
            return (purpose, input, timeout) -> {
                calls.incrementAndGet();
                return new TaskProvider.ProviderReply(
                        "suggest_evidence".equals(purpose) ? SUGGESTIONS : "{}", 5, 6);
            };
        }

        @Bean
        FakeProviderCount fakeProviderCount(AtomicInteger calls) {
            return new FakeProviderCount(calls);
        }
    }

    /** Test-launcher-only observation of fake provider entries. It is not part of the production application. */
    @RestController
    static final class FakeProviderCount {
        private final AtomicInteger calls;

        FakeProviderCount(AtomicInteger calls) {
            this.calls = calls;
        }

        @GetMapping("/test-only/provider-calls")
        Map<String, Integer> count() {
            return Map.of("count", calls.get());
        }
    }
}
