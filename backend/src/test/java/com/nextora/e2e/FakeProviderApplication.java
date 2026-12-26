package com.nextora.e2e;

import com.nextora.workspace.WorkspaceApplication;
import com.nextora.workspace.common.approval.ProviderDisclosure;
import com.nextora.workspace.llm.DeepSeekLoopbackBridge;
import com.nextora.workspace.llm.TaskProvider;
import com.sun.net.httpserver.HttpServer;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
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

    // Synthetic extraction in the extract_job schema, quoting the synthetic mixed-language ad in the Slice 4 browser run.
    // The employment-type quote is deliberately not in the ad, so it must stay review-only with no highlight.
    static final String EXTRACTION = """
            {"title":{"value":"Junior Data Analyst","quote":"Junior Data Analyst"},
             "hiringCompany":{"value":"Kai Tak Analytics Ltd","quote":"Kai Tak Analytics Ltd"},
             "posterName":null,"posterType":null,"district":null,"workMode":null,
             "salaryMinHkdMonthly":null,"salaryMaxHkdMonthly":null,
             "deadline":{"value":"2026-12-31","quote":"Apply by 2026-12-31"},
             "employmentType":{"value":"full_time","quote":"Full-time permanent role"},
             "experienceLevel":null,
             "conditions":[{"kind":"language","text":"Good written English","quote":"良好英語 Good written English"}],
             "requirements":[{"priority":"must_have","text":"SQL and Python for data analysis",
                              "quote":"SQL and Python for data analysis"}]}
            """;

    private static final AtomicInteger PROVIDER_CALLS = new AtomicInteger();
    // When set, map_requirements answers with unusable output, so the gateway's bounded retries end as a failure.
    private static final AtomicBoolean FIT_FAILS = new AtomicBoolean();
    // While set, map_requirements replies wait, so the browser can change the inputs under a check already sent.
    private static final AtomicBoolean FIT_HELD = new AtomicBoolean();

    // A synthetic map_requirements reply built only from the IDs the request admitted. The first requirement cites
    // the first claim directly, the second has no support, and any further ones cite it as transferable.
    static String fitReply(String input) {
        awaitFitRelease();
        if (FIT_FAILS.get()) {
            return "{}";
        }
        var json = new ObjectMapper();
        var source = json.readTree(input);
        var evidence = source.path("evidence");
        String first = evidence.isEmpty() ? null : evidence.get(0).path("id").asString();
        String metric = null;
        for (var claim : evidence) {
            if (claim.path("description").asString("").contains("Raised sales by 20% in one year.")) {
                metric = claim.path("id").asString();
                break;
            }
        }
        String directEvidence = metric != null ? metric : first;
        var mappings = json.createArrayNode();
        int index = 0;
        for (var requirement : source.path("requirements")) {
            var mapping = mappings.addObject();
            mapping.put("requirementId", requirement.path("id").asString());
            var cited = mapping.putArray("evidenceIds");
            if (index == 1 || first == null) {
                mapping.put("support", "none");
                mapping.put("note", "No confirmed evidence covers this.");
            } else {
                mapping.put("support", index == 0 ? "direct" : "transferable");
                cited.add(index == 0 ? directEvidence : first);
                mapping.put("note", index == 0 && metric != null
                        ? "Raised sales by 20% in one year."
                        : index == 0 ? "Synthetic evidence shows this directly." : "Related synthetic evidence.");
            }
            index++;
        }
        var reply = json.createObjectNode();
        reply.set("mappings", mappings);
        return json.writeValueAsString(reply);
    }

    // Bounded, so a browser run that never releases the reply cannot hang the server.
    private static void awaitFitRelease() {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
        while (FIT_HELD.get() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // The loopback fixture sees the Messages request, where the task input is the single user message.
    private static String userInput(tools.jackson.databind.JsonNode request) {
        var content = request.path("messages").path(0).path("content");
        return content.isString() ? content.asString() : content.path(0).path("text").asString();
    }

    private static volatile URI deepSeekLoopbackOrigin;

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
        // Command-line arguments outrank inherited environment variables. Synthetic keys make the selected model
        // available in the UI; the fixture or in-memory fake answers every call instead.
        // NEXTORA_E2E_PROVIDER picks which provider the run selects: anthropic (default) or deepseek.
        boolean deepSeek = "deepseek".equals(System.getenv("NEXTORA_E2E_PROVIDER"));
        var arguments = new java.util.ArrayList<>(java.util.List.of(args));
        if (deepSeek) {
            HttpServer fixture = startDeepSeekLoopback();
            deepSeekLoopbackOrigin = URI.create("http://127.0.0.1:" + fixture.getAddress().getPort());
            Runtime.getRuntime().addShutdownHook(new Thread(() -> fixture.stop(0)));
            arguments.add("--NEXTORA_LLM_PROVIDER=deepseek");
            arguments.add("--DEEPSEEK_API_KEY=fake-provider-only");
            arguments.add("--DEEPSEEK_MODEL=deepseek-v4-pro");
        } else {
            arguments.add("--NEXTORA_LLM_PROVIDER=anthropic");
            arguments.add("--ANTHROPIC_API_KEY=fake-provider-only");
            arguments.add("--ANTHROPIC_MODEL=" + ProviderDisclosure.DEFAULT_MODEL);
        }

        new SpringApplicationBuilder(WorkspaceApplication.class)
                .sources(FakeProviderConfig.class)
                .properties(properties)
                .run(arguments.toArray(String[]::new));
    }

    private static HttpServer startDeepSeekLoopback() throws IOException {
        var json = new ObjectMapper();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/anthropic/v1/messages", exchange -> {
            PROVIDER_CALLS.incrementAndGet();
            String requestBody;
            try (var body = exchange.getRequestBody()) {
                requestBody = new String(body.readAllBytes(), StandardCharsets.UTF_8);
            }
            var request = json.readTree(requestBody);
            String system = request.path("system").asString();
            String text = system.contains("Propose discrete evidence claims") ? SUGGESTIONS
                    : system.contains("Extract structured Job fields") ? EXTRACTION
                    : system.contains("Compare each supplied Job Requirement") ? fitReply(userInput(request)) : "{}";
            String response = """
                    {"id":"msg_fixture","type":"message","model":"fake-provider-model","role":"assistant",
                     "content":[{"type":"text","text":%s}],"stop_reason":"end_turn","stop_sequence":null,
                     "usage":{"input_tokens":5,"output_tokens":6,"cache_read_input_tokens":0}}
                    """.formatted(json.writeValueAsString(text));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (exchange; var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        return server;
    }

    @Configuration(proxyBeanMethods = false)
    static class FakeProviderConfig {
        @Bean
        AtomicInteger fakeProviderCalls() {
            return PROVIDER_CALLS;
        }

        @Bean
        @Lazy
        @Primary
        TaskProvider fakeTaskProvider(AtomicInteger calls) {
            if (deepSeekLoopbackOrigin != null) {
                return DeepSeekLoopbackBridge.forLoopback("fake-provider-only", "deepseek-v4-pro", deepSeekLoopbackOrigin);
            }
            return (purpose, input, timeout) -> {
                calls.incrementAndGet();
                String reply = switch (purpose) {
                    case "suggest_evidence" -> SUGGESTIONS;
                    case "extract_job" -> EXTRACTION;
                    case "map_requirements" -> fitReply(input);
                    default -> "{}";
                };
                return new TaskProvider.ProviderReply(reply, 5, 6);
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

        @GetMapping("/test-only/fit-hold/on")
        Map<String, Boolean> fitHoldOn() {
            FIT_HELD.set(true);
            return Map.of("fitHeld", true);
        }

        @GetMapping("/test-only/fit-hold/off")
        Map<String, Boolean> fitHoldOff() {
            FIT_HELD.set(false);
            return Map.of("fitHeld", false);
        }

        @GetMapping("/test-only/fit-fails/on")
        Map<String, Boolean> fitFailsOn() {
            FIT_FAILS.set(true);
            return Map.of("fitFails", true);
        }

        @GetMapping("/test-only/fit-fails/off")
        Map<String, Boolean> fitFailsOff() {
            FIT_FAILS.set(false);
            return Map.of("fitFails", false);
        }
    }
}
