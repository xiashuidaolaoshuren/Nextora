# Nextora

Local-first job-search workspace. This section covers model-provider configuration.

## Model provider configuration

The backend reads these environment variables at startup:

| Variable | Values and default | Purpose |
|---|---|---|
| `NEXTORA_LLM_PROVIDER` | `anthropic` (default when unset) or `deepseek` | Selects the active provider. |
| `ANTHROPIC_API_KEY` | Unset or blank means no model | Anthropic key. Used only when `anthropic` is active. |
| `ANTHROPIC_MODEL` | Default `claude-opus-5-5` | Anthropic model identifier. Used only when `anthropic` is active. |
| `DEEPSEEK_API_KEY` | Unset or blank means no model | DeepSeek key. Used only when `deepseek` is active. |
| `DEEPSEEK_MODEL` | Default `deepseek-flash` | Native DeepSeek model identifier: `deepseek-flash` or `deepseek-v4-pro`. Used only when `deepseek` is active. |

The provider setting is resolved once at startup. Restart the app to switch providers, and restart any browser session so it can disclose the new destination before a send.

Startup fails with a clear message when the selector is set to an unknown or blank value, when the active model setting names another provider's model (for example a `claude*` name under `deepseek`), or when a DeepSeek model is not one of its native identifiers. Inactive provider settings are ignored.

Only the active provider's key enables model actions. A missing or blank active key, or a key for the inactive provider, starts the app in no-model mode: model-dependent actions are unavailable, and other features keep working. Until the DeepSeek adapter is installed, selecting `deepseek` with a key also starts in no-model mode because DeepSeek is not yet registered as an available adapter.

The active provider and model are the single source for workspace status, action disclosures, confirmation fingerprints and call logs. Provider calls still require an explicit user action. No model call is made at startup, and no key is returned by the API or written to logs.

`compose.yaml` passes all five variables to the app service. It defaults an unset selector to `anthropic` while letting an explicitly blank selector reach startup validation; model defaults are applied by the backend. Do not commit real keys.
