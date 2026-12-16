package com.nextora.workspace.llm;

import org.springframework.context.annotation.Bean;

/**
 * Browser-exit test support only: registers a DeepSeek factory so the fake-provider launcher can select DeepSeek
 * before the production adapter exists (T15-B). It is deliberately not a Spring stereotype, so component scanning
 * never finds it; the launcher adds it with {@code sources(...)}. The factory is never invoked, because the
 * launcher's primary fake {@link TaskProvider} answers every call.
 */
public class FakeDeepSeekSelection {

    @Bean("deepseek")
    ProviderConfiguration.TaskProviderFactory deepSeekFactory() {
        return (apiKey, model, templates) -> {
            throw new IllegalStateException("The fake provider answers instead of this factory");
        };
    }
}
