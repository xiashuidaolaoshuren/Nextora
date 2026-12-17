package com.nextora.workspace.llm;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;

final class DeepSeekTaskProvider implements TaskProvider, AutoCloseable {
    private static final URI DEEPSEEK = URI.create("https://api.deepseek.com/anthropic");
    private final MessagesTransport transport;
    private final String model;
    private final TaskTemplates templates;
    private final JsonMapper json = JsonMapper.builder().build();

    DeepSeekTaskProvider(String key, String model, TaskTemplates templates) {
        this(key, model, templates, DEEPSEEK);
    }

    static DeepSeekTaskProvider forLoopback(String key, String model, TaskTemplates templates, URI origin) {
        if (!MessagesTransport.isLoopbackOrigin(origin)) {
            throw new IllegalArgumentException("Expected a loopback fixture endpoint");
        }
        return new DeepSeekTaskProvider(key, model, templates, URI.create(origin + "/anthropic"));
    }

    private DeepSeekTaskProvider(String key, String model, TaskTemplates templates, URI base) {
        this.model = model;
        this.templates = templates;
        transport = new MessagesTransport(key, base);
    }

    @Override
    public ProviderReply complete(String purpose, String input, Duration timeout) {
        var template = templates.forPurpose(purpose);
        var params = MessageCreateParams.builder().model(model).maxTokens(4096L)
                .system(template.system() + "\n\nReturn JSON only. Do not include prose or markdown fences. "
                        + "The response must conform to this JSON schema:\n" + json.writeValueAsString(template.schema()))
                .addUserMessage(input)
                .thinking(ThinkingConfigDisabled.builder().build()).build();
        var reply = transport.send(params, timeout);
        var counts = usage(reply);
        int inputTokens = counts.input();
        int outputTokens = counts.output();
        var error = MessagesTransport.stopError(reply.stopReason().orElse(null));
        if (error != null) throw new Failure(error, Duration.ZERO, inputTokens, outputTokens);
        var blocks = reply.content();
        if (blocks.size() != 1 || !blocks.getFirst().isText()) {
            throw new Failure(ErrorKind.INVALID_OUTPUT, Duration.ZERO, inputTokens, outputTokens);
        }
        String text = blocks.getFirst().asText().text();
        if (text == null || text.isBlank()) {
            throw new Failure(ErrorKind.INVALID_OUTPUT, Duration.ZERO, inputTokens, outputTokens);
        }
        return new ProviderReply(text, inputTokens, outputTokens);
    }

    private static Counts usage(Message reply) {
        try {
            if (reply._usage().isMissing() || reply._usage().isNull()) {
                throw new Failure(ErrorKind.INVALID_OUTPUT);
            }
            var usage = reply.usage();
            if (usage == null || usage._inputTokens().isMissing() || usage._inputTokens().isNull()
                    || usage._outputTokens().isMissing() || usage._outputTokens().isNull()) {
                throw new Failure(ErrorKind.INVALID_OUTPUT);
            }
            long cachedRead = usage.cacheReadInputTokens().orElse(0L);
            long cachedCreation = usage.cacheCreationInputTokens().orElse(0L);
            if (cachedRead < 0 || cachedCreation < 0 || usage.inputTokens() < 0 || usage.outputTokens() < 0) {
                throw new Failure(ErrorKind.INVALID_OUTPUT);
            }
            long input = Math.addExact(usage.inputTokens(), cachedRead);
            input = Math.addExact(input, cachedCreation);
            long output = usage.outputTokens();
            return new Counts(Math.toIntExact(input), Math.toIntExact(output));
        } catch (ArithmeticException | IllegalArgumentException e) {
            throw new Failure(ErrorKind.INVALID_OUTPUT);
        }
    }

    private record Counts(int input, int output) {}

    @Override
    public void close() { transport.close(); }
}
