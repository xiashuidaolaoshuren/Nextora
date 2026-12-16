package com.nextora.workspace.llm;

import com.nextora.workspace.common.approval.ProviderDisclosure;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Configuration(proxyBeanMethods = false)
class ProviderConfiguration {

    @FunctionalInterface
    interface TaskProviderFactory {
        TaskProvider create(String apiKey, String model, TaskTemplates templates);
    }

    private static final String SELECTOR_SETTING = "NEXTORA_LLM_PROVIDER";
    private static final Set<String> DEEPSEEK_NATIVE_MODELS = Set.of("deepseek-flash", "deepseek-v4-pro");

    enum Provider {
        ANTHROPIC("anthropic", "Anthropic", "ANTHROPIC", ProviderDisclosure.DEFAULT_MODEL),
        DEEPSEEK("deepseek", "DeepSeek", "DEEPSEEK", "deepseek-flash");

        final String selector;
        final String displayName;
        final String environmentPrefix;
        final String defaultModel;

        Provider(String selector, String displayName, String environmentPrefix, String defaultModel) {
            this.selector = selector;
            this.displayName = displayName;
            this.environmentPrefix = environmentPrefix;
            this.defaultModel = defaultModel;
        }

        static Provider from(Environment environment) {
            String raw = environment.getProperty(SELECTOR_SETTING);
            if (raw == null) {
                return ANTHROPIC;
            }
            return switch (raw) {
                case "anthropic" -> ANTHROPIC;
                case "deepseek" -> DEEPSEEK;
                default -> throw new IllegalStateException(
                        SELECTOR_SETTING + " must be one of: anthropic, deepseek");
            };
        }
    }

    static final class ActiveProvider {
        private final Provider provider;
        private final String model;
        private final String apiKey;
        private final TaskProviderFactory factory;

        ActiveProvider(Provider provider, Environment environment, Map<String, TaskProviderFactory> factories) {
            this.provider = provider;
            this.apiKey = environment.getProperty(provider.environmentPrefix + "_API_KEY", "");
            String requestedModel = environment.getProperty(provider.environmentPrefix + "_MODEL");
            this.model = validateModel(provider, requestedModel == null || requestedModel.isBlank()
                    ? provider.defaultModel : requestedModel);
            this.factory = factories.get(provider.selector);
        }

        private static String validateModel(Provider provider, String model) {
            String normalized = model.strip().toLowerCase(Locale.ROOT);
            if (provider == Provider.DEEPSEEK) {
                if (normalized.startsWith("claude") || !DEEPSEEK_NATIVE_MODELS.contains(model)) {
                    throw new IllegalStateException("DEEPSEEK_MODEL must be a native DeepSeek model identifier: "
                            + "deepseek-flash, deepseek-v4-pro");
                }
            } else if (normalized.startsWith("deepseek")) {
                throw new IllegalStateException(
                        "ANTHROPIC_MODEL must be an Anthropic model identifier, not a DeepSeek model");
            }
            return model;
        }

        String selector() {
            return provider.selector;
        }

        String provider() {
            return provider.displayName;
        }

        String model() {
            return model;
        }

        boolean available() {
            return !apiKey.isBlank() && factory != null;
        }

        TaskProvider create(TaskTemplates templates) {
            if (!available()) {
                throw new IllegalStateException("MODEL_UNAVAILABLE");
            }
            return factory.create(apiKey, model, templates);
        }

        ProviderDisclosure disclosure() {
            return new ProviderDisclosure(provider.displayName, model, available());
        }

        @Override
        public String toString() {
            return "ActiveProvider[" + provider.selector + "]";
        }
    }

    @Bean
    ActiveProvider activeProvider(Environment environment, Map<String, TaskProviderFactory> factories) {
        return new ActiveProvider(Provider.from(environment), environment, factories);
    }

    @Bean
    ProviderDisclosure providerDisclosure(ActiveProvider active) {
        return active.disclosure();
    }

    @Bean("anthropic")
    TaskProviderFactory anthropicTaskProviderFactory() {
        return ClaudeTaskProvider::new;
    }

    @Bean("deepseek")
    TaskProviderFactory deepseekTaskProviderFactory() {
        return DeepSeekTaskProvider::new;
    }

    @Bean(destroyMethod = "close")
    @Lazy
    TaskProvider taskProvider(ActiveProvider active, TaskTemplates templates) {
        return active.create(templates);
    }
}
