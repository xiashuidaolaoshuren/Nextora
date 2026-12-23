# Nextora

Local-first job-search workspace for one Candidate, initially for Hong Kong. A single Spring Boot app serves the browser UI and the public API, with PostgreSQL and a local CV file volume behind it.

## Run locally with Docker Compose

Prerequisites: Docker Engine or Docker Desktop with Compose v2. The image build compiles the frontend and backend; no host Java or Node installation is needed to run the app.

1. Copy the environment template and set a local-only database password in `.env`:

   ```sh
   cp .env.example .env
   # edit POSTGRES_PASSWORD in .env; never commit .env
   ```

2. Start the workspace and open <http://127.0.0.1:8080/>:

   ```sh
   docker compose up --build
   ```

The app waits for a healthy PostgreSQL service and applies Flyway migrations on startup. Only the app publishes a port, on loopback (`127.0.0.1:8080`); the database has no host port. Named volumes `pg-data` and `cv-data` persist the database and uploaded CV originals. `/var/lib/nextora/cv-scratch` is a container-local `tmpfs` used for parsing and is discarded when the app container is replaced.

`docker compose stop` stops both services. `docker compose down` removes the containers and network but keeps the named volumes; `docker compose up` reuses them. `docker compose down -v` permanently deletes the volumes and all local Candidate data.

This is a single-user local deployment with no authentication boundary. Keep it on loopback; do not expose it to untrusted networks without adding authentication and other security controls.

### Local settings

Compose reads these variables from `.env` (or the process environment):

| Variable | Default | Purpose |
|---|---|---|
| `POSTGRES_USER` | `nextora` | Local database user. |
| `POSTGRES_PASSWORD` | required | Local database password; set a local-only value. |
| `POSTGRES_DB` | `nextora` | Local database name. |
| `NEXTORA_LOCAL_USER_ID` | `00000000-0000-4000-8000-000000000001` | Identity resolved for the single Candidate. Keep it stable for the same workspace; changing it resolves a different Candidate and leaves records owned by the previous identity unseen. |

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

Only the active provider's key enables model actions. A missing or blank active key, or a key for the inactive provider, starts the app in no-model mode: model-dependent actions are unavailable, and other features keep working.

The active provider and model are the single source for workspace status, action disclosures, confirmation fingerprints and call logs. Provider calls still require an explicit user action. No model call is made at startup, and no key is returned by the API or written to logs.

`compose.yaml` passes all five variables to the app service. It defaults an unset selector to `anthropic` while letting an explicitly blank selector reach startup validation; model defaults are applied by the backend. Do not commit real keys.

## Local data, provider calls and privacy

- Candidate records, extracted CV text, deletion markers and call metadata are stored in local PostgreSQL. Uploaded CV originals are stored unchanged in the `cv-data` volume. The app serves CV content only through its API after ownership and lifecycle checks; the storage directory is not served directly.
- CV parsing is local (PDF, DOC and DOCX; no OCR). Temporary parser files use the bounded scratch filesystem. Low-text or failed extraction keeps the original and a coded extraction state for manual use.
- There is no telemetry.
- Uploading, pasting, saving or editing inputs makes no provider call. A model action requires an explicit request after a disclosure that names the active provider, purpose and data categories.
- Each task sends only its minimized payload: Job extraction sends sanitized Job text; CV evidence suggestions send extracted CV text; Evidence Fit refresh sends Job Requirements and Confirmed Evidence Items with their needed attributes. Raw files, Profile data, unrelated records and source URLs are not sent.
- The gateway allows at most three attempts per action (one initial attempt and up to two retries within the action budget). `llm_call_log` stores call metadata per attempt, never Job or CV text, provider bodies or secrets.
- Remote provider processing and retention are governed by the active provider's terms. Local deletion cannot retract data already sent to a provider or files already downloaded in an export.

## Export, deletion and recovery

### Portable export

Download from Settings or `GET /api/v1/workspace/export`. The response is an attachment named `nextora-workspace-v1.zip` with `no-store` caching. The archive contains:

- `manifest.json`: `formatVersion: 1`, the eight JSON resources under `resources` (`name` and `entry`), and `cvFiles`, which maps each included CV version ID to `cvs/<id>.<ext>`.
- UTF-8 JSON resources: `profile.json`, `jobs.json`, `applications.json`, `application-events.json`, `evidence.json`, `matches.json`, `cv-versions.json` and `model-calls.json`.
- Unchanged CV originals for active and archived CV versions only, under `cvs/`, with each version ID mapped to its entry by `manifest.json`'s `cvFiles`. Available extracted text is in `cv-versions.json` as `extractedText`. Pending and deleted CVs appear as minimal markers in `cv-versions.json` without file bytes, extracted text, filename, label, file key or parent metadata.

An export contains only the current Candidate's visible records. `evidence.json` includes suggested and rejected Evidence Items as well as confirmed ones, each with its status; unconfirmed items from a CV whose deletion was accepted are left out. The export also excludes pending CV content, secrets, internal paths and raw provider payloads. It is a portable data export, not a backup: there is no import or restore endpoint. Treat the ZIP as sensitive data.

**Export limits and retries.** For the current Candidate, one export can run at a time across browser tabs and API clients. If another export is already active, the API returns `503` with code `EXPORT_BUSY`; wait for it to finish or reach its delivery deadline, then retry. The default 60-second delivery deadline starts when ZIP streaming begins, after snapshot preparation; it does not limit the whole request.

A delivery deadline expiry, a CV read failure, or accepted deletion of included CV data or the workspace during streaming can interrupt a download before the archive is complete. A failure before streaming starts can return `503` with code `EXPORT_UNAVAILABLE`; after response headers are sent, an HTTP `200` response can still contain an incomplete ZIP. Settings checks ZIP structure before saving. For direct API use, verify the archive with a ZIP reader, discard incomplete copies, and request a new export. While delete-all is pending, `409` with code `WORKSPACE_DELETION_PENDING` refuses export; wait for status `ready` before retrying. An export after deletion finishes does not recover deleted data.

### CV deletion and delete-all

- **Permanent CV deletion** is confirmed in the UI (CVs page). It first commits a redacted `deletion_pending` state, immediately blocking new content reads, default selection and CV pins while keeping an existing Application pin. Cleanup removes the original, extracted text and unconfirmed CV-derived Evidence Items, then leaves a minimal `deleted` history marker. Confirmed Evidence Items survive. Cleanup retries every two seconds on I/O errors and resumes from PostgreSQL after an app restart.
- **Delete-all** (Settings page) requires an explicit approval. Once accepted it returns `202` with state `pending` and the next generation. While pending, new writes and owned content reads or export return `409` with code `WORKSPACE_DELETION_PENDING`, while `GET /api/v1/workspace/delete-all` reports progress. A durable worker resumes after restart and clears the Candidate's records, app-managed CV files, extracted text, call logs, Evidence, CV history markers and temporary staging. When it completes, the status returns `ready` at the new generation, an export is empty (no `cvs/` entries), and the workspace can be reused without redeploying.

### Restart and recovery

- `docker compose restart` restarts both services with the same volumes. `docker compose down` followed by `docker compose up` also keeps the named volumes while `-v` is not used.
- On startup, Flyway applies pending migrations. Pending CV cleanup and an accepted delete-all resume automatically from database state; an interrupted provider action is abandoned without resending. A deliberate retry after a terminal or interrupted result uses a fresh action ID and confirmation.
- Startup reads provider settings once. After editing `.env` (for example switching provider), recreate the app with `docker compose up -d --build` (or `docker compose up -d` when only the environment changed) and reload browser sessions so disclosures show the active destination.

## Verify the backend release

From `backend`, with JDK 25 (the project target; the image uses Eclipse Temurin 25) and Docker available for Testcontainers PostgreSQL 18:

```sh
./mvnw verify
```

On Windows Command Prompt use `mvnw.cmd verify`. In Git Bash or POSIX shells the wrapper script needs LF line endings; Git for Windows may check it out with CRLF. If `./mvnw` fails on a CRLF wrapper, convert it first with `sed -i 's/\r$//' mvnw` and run `sh ./mvnw verify`.

The Maven Wrapper downloads Maven 3.9.9. Tests use real PostgreSQL containers and fake or loopback model providers; no live provider call is made and no key is needed. The suite covers ownership and foreign references (`SwappedCurrentUserTest`, `JobIntakeIsolationTest`, `CvApiTest`), history and replay (`StatusActionTest`), disabled-provider and consent/retry behavior (`llm/DisabledModelGatewayTest`, `llm/ProviderAttemptTest`, `JobExtractionApiTest`, `EvidenceSuggestionApiTest`, `EvidenceFitApiTest`), and export, CV cleanup and delete-all recovery (`WorkspaceDataApiTest`, `WorkspaceExportTest`, `CvLifecycleTest`, `WorkspacePurgeRecoveryTest`). Live extraction-quality evaluation against a real model is a separate, opt-in step that needs explicit authorization.

Dated release verification evidence for the packaged Compose build is recorded in the workspace core implementation plan's changelog (`docs/superpowers/plans/2026-11-11-workspace-core-plan.md`).
