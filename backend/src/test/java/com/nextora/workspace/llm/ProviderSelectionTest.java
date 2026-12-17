package com.nextora.workspace.llm;

import com.nextora.workspace.common.approval.ProviderDisclosure;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.ConfigurableEnvironment;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProviderSelectionTest {

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class ConstructionProbe {
        static final java.util.concurrent.atomic.AtomicInteger CLAUDE_CONSTRUCTIONS =
                new java.util.concurrent.atomic.AtomicInteger();
        static final java.util.concurrent.atomic.AtomicInteger DEEPSEEK_CONSTRUCTIONS =
                new java.util.concurrent.atomic.AtomicInteger();

        @org.springframework.context.annotation.Bean
        static org.springframework.beans.factory.config.BeanPostProcessor constructionProbe() {
            return new org.springframework.beans.factory.config.BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof ClaudeTaskProvider) {
                        CLAUDE_CONSTRUCTIONS.incrementAndGet();
                    }
                    if (bean instanceof DeepSeekTaskProvider) {
                        DEEPSEEK_CONSTRUCTIONS.incrementAndGet();
                    }
                    return bean;
                }
            };
        }
    }

    private static ProviderConfiguration.ActiveProvider active(
            java.util.Map<String, ProviderConfiguration.TaskProviderFactory> factories, String... settings) {
        var environment = new org.springframework.mock.env.MockEnvironment();
        for (int i = 0; i < settings.length; i += 2) {
            environment.setProperty(settings[i], settings[i + 1]);
        }
        return new ProviderConfiguration.ActiveProvider(
                ProviderConfiguration.Provider.from(environment), environment, factories);
    }

    private final TaskTemplates templates = new TaskTemplates();
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> {
                if (context.getEnvironment() instanceof ConfigurableEnvironment environment) {
                    environment.getPropertySources().remove("systemEnvironment");
                }
            })
            .withUserConfiguration(ProviderConfiguration.class)
            .withBean(TaskTemplates.class);

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static List<String> fieldValues(Object target) {
        List<String> values = new ArrayList<>();
        for (Field field : target.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                values.add(String.valueOf(field.get(target)));
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
        return values;
    }

    @Test
    void invalidSelectorFailsStartup() {
        runner.withPropertyValues("NEXTORA_LLM_PROVIDER=bogus")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootCause(context.getStartupFailure()).getMessage())
                            .contains("NEXTORA_LLM_PROVIDER")
                            .contains("anthropic")
                            .contains("deepseek")
                            .doesNotContain("bogus");
                });
    }

    @Test
    void blankSelectorFailsStartup() {
        for (String blank : new String[] {"", "   "}) {
            runner.withPropertyValues("NEXTORA_LLM_PROVIDER=" + blank)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(rootCause(context.getStartupFailure()).getMessage())
                                .contains("NEXTORA_LLM_PROVIDER")
                                .contains("anthropic")
                                .contains("deepseek");
                    });
        }
    }

    @Test
    void unsetSelectorDefaultsToAnthropic() {
        runner.withPropertyValues("ANTHROPIC_API_KEY=anthropic-key")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ProviderConfiguration.ActiveProvider active =
                            context.getBean(ProviderConfiguration.ActiveProvider.class);
                    assertThat(active.selector()).isEqualTo("anthropic");
                    ProviderDisclosure disclosure = context.getBean(ProviderDisclosure.class);
                    assertThat(disclosure.provider()).isEqualTo("Anthropic");
                    assertThat(disclosure.model()).isEqualTo("claude-opus-5-5");
                    assertThat(disclosure.available()).isTrue();
                });
    }

    @Test
    void deepseekSelectionUsesItsOwnKeyAndModel() {
        runner
                .withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "ANTHROPIC_API_KEY=anthropic-key",
                        "ANTHROPIC_MODEL=claude-opus-5-5",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=deepseek-v4-pro")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ProviderConfiguration.ActiveProvider active =
                            context.getBean(ProviderConfiguration.ActiveProvider.class);
                    assertThat(active.selector()).isEqualTo("deepseek");
                    assertThat(active.provider()).isEqualTo("DeepSeek");
                    assertThat(active.model()).isEqualTo("deepseek-v4-pro");
                    assertThat(active.available()).isTrue();
                    ProviderDisclosure disclosure = context.getBean(ProviderDisclosure.class);
                    assertThat(disclosure.provider()).isEqualTo("DeepSeek");
                    assertThat(disclosure.model()).isEqualTo("deepseek-v4-pro");
                    assertThat(disclosure.available()).isTrue();
                    assertThat(fieldValues(disclosure))
                            .doesNotContain("deepseek-key", "anthropic-key");
                });
    }

    @Test
    void inactiveKeyDoesNotEnableSelectedProvider() {
        runner.withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "ANTHROPIC_API_KEY=anthropic-key",
                        "ANTHROPIC_MODEL=claude-opus-5-5",
                        "DEEPSEEK_API_KEY=",
                        "DEEPSEEK_MODEL=deepseek-flash")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ProviderDisclosure disclosure = context.getBean(ProviderDisclosure.class);
                    assertThat(disclosure.provider()).isEqualTo("DeepSeek");
                    assertThat(disclosure.available()).isFalse();
                    assertThat(context.getBean(ProviderConfiguration.ActiveProvider.class).available()).isFalse();
                });
        runner.withPropertyValues(
                        "ANTHROPIC_API_KEY=",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ProviderDisclosure disclosure = context.getBean(ProviderDisclosure.class);
                    assertThat(disclosure.provider()).isEqualTo("Anthropic");
                    assertThat(disclosure.available()).isFalse();
                });
    }

    @Test
    void deepseekRejectsClaudeAliasesEvenWithoutKey() {
        for (String alias : new String[] {"claude-opus-5-5", "CLAUDE-SONNET-5-5", " claude-haiku-5-5 "}) {
            runner.withPropertyValues(
                            "NEXTORA_LLM_PROVIDER=deepseek",
                            "DEEPSEEK_API_KEY=",
                            "DEEPSEEK_MODEL=" + alias)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(rootCause(context.getStartupFailure()).getMessage())
                                .contains("DEEPSEEK_MODEL")
                                .contains("deepseek-flash")
                                .contains("deepseek-v4-pro")
                                .doesNotContain(alias);
                    });
        }
    }

    @Test
    void deepseekRejectsNonNativeModel() {
        for (String model : new String[] {"deepseek-v4-flash", "deepseek-future"}) {
            runner.withPropertyValues(
                            "NEXTORA_LLM_PROVIDER=deepseek",
                            "DEEPSEEK_API_KEY=deepseek-key",
                            "DEEPSEEK_MODEL=" + model)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(rootCause(context.getStartupFailure()).getMessage())
                                .contains("DEEPSEEK_MODEL")
                                .contains("deepseek-flash")
                                .contains("deepseek-v4-pro");
                    });
        }
    }

    @Test
    void anthropicRejectsDeepSeekModelEvenWithoutKey() {
        runner.withPropertyValues("ANTHROPIC_API_KEY=", "ANTHROPIC_MODEL=deepseek-flash")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootCause(context.getStartupFailure()).getMessage())
                            .contains("ANTHROPIC_MODEL")
                            .doesNotContain("deepseek-flash");
                });
    }

    @Test
    void anthropicAcceptsClaudeOverride() {
        runner.withPropertyValues(
                        "ANTHROPIC_API_KEY=anthropic-key",
                        "ANTHROPIC_MODEL=claude-sonnet-5-5")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).model())
                            .isEqualTo("claude-sonnet-5-5");
                });
    }

    @Test
    void inactiveModelSettingsAreIgnored() {
        runner.withPropertyValues(
                        "ANTHROPIC_API_KEY=anthropic-key",
                        "ANTHROPIC_MODEL=claude-opus-5-5",
                        "DEEPSEEK_MODEL=claude-opus-5-5")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).provider()).isEqualTo("Anthropic");
                });
        runner.withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=deepseek-v4-pro",
                        "ANTHROPIC_MODEL=deepseek-flash")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).model()).isEqualTo("deepseek-v4-pro");
                });
    }

    @Test
    void keyedProviderWithoutRegisteredFactoryIsUnavailable() {
        var active = active(java.util.Map.of(),
                "NEXTORA_LLM_PROVIDER", "deepseek",
                "DEEPSEEK_API_KEY", "deepseek-key",
                "DEEPSEEK_MODEL", "deepseek-flash");
        assertThat(active.available()).isFalse();
        ProviderDisclosure disclosure = active.disclosure();
        assertThat(disclosure.available()).isFalse();
        assertThat(disclosure.provider()).isEqualTo("DeepSeek");
        assertThat(disclosure.model()).isEqualTo("deepseek-flash");
    }

    @Test
    void registeredFactoryAndKeyMakeProviderAvailableWithoutConstructingIt() {
        int deepSeekBefore = ConstructionProbe.DEEPSEEK_CONSTRUCTIONS.get();
        runner.withUserConfiguration(ConstructionProbe.class)
                .withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=deepseek-v4-pro")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).available()).isTrue();
                    assertThat(context.getBean(ProviderConfiguration.ActiveProvider.class).available()).isTrue();
                    assertThat(ConstructionProbe.DEEPSEEK_CONSTRUCTIONS.get()).isEqualTo(deepSeekBefore);
                });
    }

    @Test
    void blankKeyWithRegisteredFactoryStaysUnavailable() {
        runner
                .withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "DEEPSEEK_API_KEY=   ",
                        "DEEPSEEK_MODEL=deepseek-flash")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).available()).isFalse();
                    assertThat(context.getBean(ProviderDisclosure.class).provider()).isEqualTo("DeepSeek");
                });
    }

    @Test
    void inactiveRegisteredFactoryDoesNotEnableActiveProvider() {
        runner.withPropertyValues("ANTHROPIC_API_KEY=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ProviderDisclosure disclosure = context.getBean(ProviderDisclosure.class);
                    assertThat(disclosure.provider()).isEqualTo("Anthropic");
                    assertThat(disclosure.available()).isFalse();
                });
    }

    @Test
    void selectedFactoryReceivesTheActiveKeyAndModelFromAFactoryMap() {
        var creations = new java.util.ArrayList<String>();
        TaskProvider[] created = new TaskProvider[1];
        var active = active(java.util.Map.of("deepseek", (key, model, templates) -> {
            creations.add(key + "/" + model);
            created[0] = (purpose, input, timeout) -> new TaskProvider.ProviderReply("{}", 1, 1);
            return created[0];
        }),
                "NEXTORA_LLM_PROVIDER", "deepseek",
                "ANTHROPIC_API_KEY", "anthropic-key",
                "DEEPSEEK_API_KEY", "deepseek-key",
                "DEEPSEEK_MODEL", "deepseek-v4-pro");
        assertThat(creations).isEmpty();
        TaskProvider first = active.create(templates);
        assertThat(first).isSameAs(created[0]);
        assertThat(creations).containsExactly("deepseek-key/deepseek-v4-pro");
    }

    @Test
    void anthropicDefaultResolvesClaudeAdapterOnceThroughActiveSettings() {
        int claudeBefore = ConstructionProbe.CLAUDE_CONSTRUCTIONS.get();
        runner.withUserConfiguration(ConstructionProbe.class)
                .withPropertyValues(
                        "ANTHROPIC_API_KEY=anthropic-key",
                        "ANTHROPIC_MODEL=claude-sonnet-5-5",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=deepseek-v4-pro")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(ConstructionProbe.CLAUDE_CONSTRUCTIONS.get()).isEqualTo(claudeBefore);
                    TaskProvider first = context.getBean(TaskProvider.class);
                    assertThat(first).isInstanceOf(ClaudeTaskProvider.class);
                    assertThat(context.getBean(TaskProvider.class)).isSameAs(first);
                    assertThat(ConstructionProbe.CLAUDE_CONSTRUCTIONS.get()).isEqualTo(claudeBefore + 1);
                });
    }

    @Test
    void deepseekDefaultResolvesProductionAdapterOnceThroughActiveSettings() {
        int deepSeekBefore = ConstructionProbe.DEEPSEEK_CONSTRUCTIONS.get();
        int claudeBefore = ConstructionProbe.CLAUDE_CONSTRUCTIONS.get();
        runner.withUserConfiguration(ConstructionProbe.class)
                .withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "ANTHROPIC_API_KEY=anthropic-key",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=deepseek-v4-pro")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ProviderDisclosure disclosure = context.getBean(ProviderDisclosure.class);
                    assertThat(disclosure.provider()).isEqualTo("DeepSeek");
                    assertThat(disclosure.model()).isEqualTo("deepseek-v4-pro");
                    assertThat(disclosure.available()).isTrue();
                    assertThat(ConstructionProbe.DEEPSEEK_CONSTRUCTIONS.get()).isEqualTo(deepSeekBefore);
                    TaskProvider first = context.getBean(TaskProvider.class);
                    assertThat(first).isInstanceOf(DeepSeekTaskProvider.class);
                    assertThat(context.getBean(TaskProvider.class)).isSameAs(first);
                    assertThat(ConstructionProbe.DEEPSEEK_CONSTRUCTIONS.get()).isEqualTo(deepSeekBefore + 1);
                    assertThat(ConstructionProbe.CLAUDE_CONSTRUCTIONS.get()).isEqualTo(claudeBefore);
                });
    }

    @Test
    void requestingProviderWithoutRegisteredFactoryFailsUnavailable() {
        var active = active(java.util.Map.of(),
                "NEXTORA_LLM_PROVIDER", "deepseek",
                "DEEPSEEK_API_KEY", "deepseek-key",
                "DEEPSEEK_MODEL", "deepseek-flash");
        assertThat(active.available()).isFalse();
        assertThatThrownBy(() -> active.create(templates))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("MODEL_UNAVAILABLE");
    }

    @Test
    void defaultModelWhenUnsetOrBlank() {
        runner.withPropertyValues("NEXTORA_LLM_PROVIDER=deepseek", "DEEPSEEK_API_KEY=deepseek-key")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).model()).isEqualTo("deepseek-flash");
                });
        runner.withPropertyValues(
                        "NEXTORA_LLM_PROVIDER=deepseek",
                        "DEEPSEEK_API_KEY=deepseek-key",
                        "DEEPSEEK_MODEL=   ")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ProviderDisclosure.class).model()).isEqualTo("deepseek-flash");
                });
    }
}
