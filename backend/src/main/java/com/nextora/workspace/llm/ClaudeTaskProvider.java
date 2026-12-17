package com.nextora.workspace.llm;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.errors.AnthropicInvalidDataException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

final class ClaudeTaskProvider implements TaskProvider, AutoCloseable {
    private static final URI ANTHROPIC = URI.create("https://api.anthropic.com");
    private final MessagesTransport transport;
    private final String model;
    private final TaskTemplates templates;
    private final JsonMapper json = JsonMapper.builder().build();

    ClaudeTaskProvider(String key, String model, TaskTemplates templates) {
        this(key, model, templates, ANTHROPIC);
    }

    static ClaudeTaskProvider forLoopback(String key, String model, TaskTemplates templates, URI base) {
        if (!MessagesTransport.isLoopbackOrigin(base)) {
            throw new IllegalArgumentException("Expected a loopback fixture endpoint");
        }
        return new ClaudeTaskProvider(key, model, templates, base);
    }

    private ClaudeTaskProvider(String key, String model, TaskTemplates templates, URI base) {
        this.model = model;
        this.templates = templates;
        transport = new MessagesTransport(key, base);
    }

    @Override
    public ProviderReply complete(String purpose, String input, Duration timeout) {
        var template = templates.forPurpose(purpose);
        Map<String, Object> properties = json.convertValue(template.schema(), new TypeReference<>() {});
        Map<String, JsonValue> schemaProperties = new HashMap<>();
        properties.forEach((key, value) -> schemaProperties.put(key, JsonValue.from(value)));
        var schema = JsonOutputFormat.Schema.builder().putAllAdditionalProperties(schemaProperties).build();
        var params = MessageCreateParams.builder().model(model).maxTokens(4096L)
                .system(template.system()).addUserMessage(input)
                .outputConfig(OutputConfig.builder().format(JsonOutputFormat.of(schema)).build()).build();
        try {
            var reply = transport.send(params, timeout);
            var stop = reply.stopReason().orElse(null);
            int inputTokens = Math.toIntExact(reply.usage().inputTokens());
            int outputTokens = Math.toIntExact(reply.usage().outputTokens());
            var error = MessagesTransport.stopError(stop);
            if (error != null) throw new Failure(error, Duration.ZERO, inputTokens, outputTokens);
            String text = null;
            for (var block : reply.content()) {
                if (block.isThinking() || block.isRedactedThinking()) continue;
                if (!block.isText() || text != null) {
                    throw new Failure(ErrorKind.INVALID_OUTPUT, Duration.ZERO, inputTokens, outputTokens);
                }
                text = block.asText().text();
            }
            if (text == null) throw new Failure(ErrorKind.INVALID_OUTPUT, Duration.ZERO, inputTokens, outputTokens);
            return new ProviderReply(text, inputTokens, outputTokens);
        } catch (AnthropicInvalidDataException | IllegalStateException | NullPointerException | ArithmeticException e) {
            throw new Failure(ErrorKind.INVALID_OUTPUT);
        }
    }

    @Override
    public void close() { transport.close(); }
}
