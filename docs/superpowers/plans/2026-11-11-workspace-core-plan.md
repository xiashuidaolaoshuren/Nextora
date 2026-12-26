# Implementation plan: Workspace core

- **Spec:** [Workspace Core: Design Spec](../specs/2026-11-11-workspace-core-design.md)
- **Created:** 2026-11-23
- **Status:** Proposed for approval. This is the type-1 task map, not authorization to implement.
- **Goal:** A Candidate can save a Job, understand its conditions and supporting evidence, and track a real Application attempt locally. Deliver the manual path first; model assistance is optional and never required to track an Application.

## Discovery and scope

- **Reuse:** [GLOSSARY.md](../../../GLOSSARY.md) for domain terms, [ADRs 0001–0007](../../adr/) for boundaries, and the [UI brief](../../design/ui-brief.md) and [prototype notes](../../design/prototype-notes.md) for presentation and known gaps. The tracked tree contains documentation only; there are no runtime modules, tests, or toolchain files to extend. The spec still says “Draft for review”; this plan treats the user's system-design completion as the handoff to planning. It does not change the spec's status or content.
- **Constraints:** One Spring Boot application, one PostgreSQL database, local file storage, one same-origin browser app, no telemetry. Every domain operation is reachable through the public backend API. Every user-owned record is scoped to `CurrentUser`; UI state and opaque IDs are not ownership checks. The spec governs behavior when the prototype differs.
- **Anti-goals:** No reuse of prototype or reference-product code/assets, no fetching source links, no OCR, no scores or bands, no generated application materials, no hosted auth, no agent, and no import or restore. English ships; Chinese inputs work without script conversion. Prototype sample controls are not production features.

## Planning decisions

| Spec open item | Decision for this plan |
|---|---|
| Java and Spring Boot | Eclipse Temurin Java **25 LTS**, Spring Boot **4.1.3**, Maven Wrapper, Spring MVC and explicit Spring JDBC queries/transactions. Use PostgreSQL **18** in Compose and Testcontainers, and Flyway for incremental schema changes. [Java LTS roadmap](https://adoptium.net/support/), [Boot requirements](https://docs.spring.io/spring-boot/4.1/system-requirements.html), [4.1.3 release](https://github.com/spring-projects/spring-boot/releases/tag/v4.1.3). |
| Web and API tooling | React + TypeScript (Vite, npm lockfile), Tailwind and shadcn/ui. OpenAPI 3.0.3 contract checked in and served from the backend; generate TypeScript paths with [`openapi-typescript`](https://openapi-ts.dev/) and use `openapi-fetch` for transport. Validate actual HTTP requests/responses against the contract; generated types alone do not prove conformance. JUnit and Testcontainers for server tests, Vitest/Testing Library for component behavior, Playwright for real browser-to-backend checks. Pin remaining tool versions at bootstrap. |
| Provider SDK | Use the official [`com.anthropic:anthropic-java:3.5.0`](https://github.com/anthropics/anthropic-sdk-java/releases/tag/v3.5.0) inside the Claude adapter only. Its Messages API supports structured responses and explicit client timeouts/retries. Use `ANTHROPIC_API_KEY` and a configurable model (`ANTHROPIC_MODEL`, default `claude-opus-5-5`); no implicit credentials. T8 verifies the pinned dependency and wire behavior locally before the adapter is used. No live calls for this plan. **Added 2026-12-15 (Slice 3A):** `NEXTORA_LLM_PROVIDER` selects `anthropic` (default) or `deepseek`; DeepSeek has its own key and model variables. The DeepSeek adapter is expected to reuse this SDK against DeepSeek's Anthropic-compatible endpoint, subject to T15-B's type-2 plan. [DeepSeek Anthropic API guide](https://api-docs.deepseek.com/guides/anthropic_api). |
| CV storage and deletion marker | Local directory in a Compose volume, opaque per-owner file keys behind `CvFileStore`, no direct serving from that directory. PostgreSQL stores extracted text, metadata and lifecycle state. Use [Apache Tika 3.3.3](https://tika.apache.org/) with only the required PDF/Word parsers; verify PDF, DOC and DOCX on fixtures in T7-B. Deleted marker retains ID, owner, lifecycle state and deletion timestamp for history; no filename, label, text, file key, or parent metadata on the marker. |
| Eligibility rule table | A versioned, allowlisted recognizer over explicit English and Chinese conditions; unrecognized or ambiguous wording remains `unknown`. The first supported families and representative fixtures are below. Keep recognition distinct from comparison; an extracted `mandatory` flag is not evidence of a mandatory condition. |
| Extraction quality set | Check in author-written, privacy-safe representative HK ads: at least one English, one Traditional Chinese and one mixed ad, plus ambiguity and poor-structure cases. Use fictional companies and expected fields/quotes. Add real ads only with permission to keep and send them. The live evaluation is opt-in and outside normal verification. |
| Export and delete-all | Versioned ZIP: UTF-8 `manifest.json`, machine-readable JSON by resource, and unchanged available CV files under opaque IDs with a manifest mapping. Include retained markers and call metadata, not secrets, internal paths or provider payloads. No import/restore promise. Delete-all clears the Candidate's app-managed records/files, including retained markers, pending cleanup and call logs, but cannot retract downloaded exports or already-sent provider data. |
| Language and preferences | Use explicit comparable values only. Compare language levels on one recognized ordered scale per language; spoken and written qualifiers not represented by the profile stay `unknown`. Compare district/work mode/employment type/desired level by normalized codes; compare a salary floor only with an explicit comparable HKD pay period (use monthly HKD in v1; a range straddling the floor is `unknown`). Target roles are stored preferences, not an eligibility rule. See the fit and preference boundaries below. |
| Translation | Use [`react-intl` / FormatJS](https://formatjs.github.io/docs/react-intl/) and ICU JSON messages with named arguments and plurals. Scan visible text and accessibility attributes for uncataloged literals; extract ID usage, validate ICU syntax, and compare keys with every non-test catalog. Use `Intl` for locale-aware dates/numbers with an English fallback and HK timezone for assessment/deadline dates. Pseudo-locale is test-only. Chinese catalog content/review stays deferred (spec §14.9). |

**Planning choices to review at approval.** The spec asks for an employment-type preference comparison (§7.5) but does not list a matching profile field (§6); add an optional `preferredEmploymentTypes` list, never infer it. Record the salary floor as monthly HKD and never infer periods for a Job. Expose confirmed Job removal only for Jobs without Applications (`JOB_HAS_APPLICATIONS` otherwise), so removing an original cannot silently erase tracking history. Export and delete-all get a minimal settings surface: they are in product scope (§11), although excluded from the prototype brief. Direct moves to `applied` remain allowed but require backend-verified confirmation (§15.1); the tracker never submits an external application.

### Initial deterministic rules and fixture boundaries

| Family | Supported comparison | Must remain unknown / never become a failure by inference |
|---|---|---|
| HK work rights | Explicit permanent-residency requirement (e.g. “Hong Kong permanent residents only” / “只限香港永久性居民”); explicit current permission; explicit employer sponsorship **to start**. Evaluate each against its own self-reported fact. For a combined no-sponsorship-now-or-future condition, assess a definite start contradiction if known, but never infer a future fact or report a full pass from start alone. | HKID alone (the *Permanent* Identity Card explicitly required does count), permanent residency offered as one of several alternatives, visa labels or notes, restricted permission when its effect cannot be established, and unspecified or solely future sponsorship. |
| Languages | Recognized language and level, including Cantonese, English and Mandarin; compare only matching scope and a shared ordered level (e.g. basic, conversational, proficient, fluent). Define deliberate EN/ZH phrase-to-level mappings and test their equality boundaries. One quote may state several languages; each with a clear level becomes its own condition. | Omitted languages, incomparable notions of proficiency, requirements with unsupported modality or qualifiers, generic “Chinese”/中文, and “A or B” language alternatives. |
| Graduation | Explicit cohorts, date ranges (including consecutive years such as “graduated in 2024 or 2025”) and recognizable relative windows (e.g. “graduated within the past two years” / “須於過去兩年內畢業”). Select most recent completed degree in scope; consider expected dates only if explicitly allowed. Honor an explicit reference date or resolvable event; otherwise only an unstated reference falls back to HK assessment date. For month precision, assess the entire possible date interval. | Invitations or vague recency (including 應屆畢業生 without a year), non-consecutive years, “or later”, a named event with no date, only expected graduation when completion is required, and a month that straddles a cutoff. An expected date never becomes completed when time passes. |
| Full-time Work Experience | Explicit comparable inclusive total caps (e.g. “no more than two years of full-time work experience” / “全職工作經驗不得超過兩年”). Compare total months, including zero; exactly 24 months passes a two-year cap. | Post-graduation or role-specific totals when the profile cannot establish comparability. Ordinary minima and level descriptions are informational, not v1 eligibility caps. |
| Preference Match | Separate `match`, `mismatch`, or `unknown` results, including desired level versus the Job's explicit level. For comparable salary range, all at/above floor matches and all below mismatches. | A missing or partially comparable value never becomes an eligibility result; graduation and experience never set desired level. |

Start with positive, negative and near-miss fixtures for these families; require an exact original substring **and** code recognition for an unreviewed extracted condition to establish an outcome. Exact means no script conversion, whitespace normalization, or case-folding of the quote check. A separate duplicate key or sanitization may normalize a copy; neither may supply a quote offset in the original. Highlight only verified spans; show an unverified quote as such, with no fabricated highlight.

## Subsystem and file map

All **Create** paths below are provisional; a brace or suffix describes a small group of related files, not one file. Backend paths in the table are relative to `backend/src/main/java/com/nextora/workspace/` unless otherwise specified. Tests mirror the corresponding modules/features. Implementations call module facades, not another module's repositories.

| Subsystem / path | Action | Responsibility | Public surface |
|---|---|---|---|
| Runtime: `compose.yaml`, `.env.example`, `backend/Dockerfile` | Create | Local startup, environment contract and repeatable build/image | `docker compose up --build`; one loopback app port, no host database/file-store port |
| Runtime: `backend/pom.xml`, Maven Wrapper files, `WorkspaceApplication.java` | Create | Pin build/toolchain; boot the modular monolith | Maven test/verify; single server entrypoint |
| Contract: `api/openapi.yaml` | Create | Versioned wire schema and stable operation IDs | `GET /api/v1/openapi.yaml`; resources below |
| Common: `common/CurrentUser.java`, `LocalCurrentUser.java`, `OwnerWorkGate.java` | Create | Resolve Candidate; implement fixed local user; coordinate owned writes, publication and purge | `CurrentUser.userId()`, `OwnerWorkGate` transaction and admission contracts |
| Common: `common/api/ProblemMapper.java`, `common/approval/ActionConfirmation.java` | Create | Map typed failures to codes; independently issue/verify action-bound confirmations | Problem response; `issue(intent)` / `verify(token, intent)` on trusted interaction path |
| Persistence: `backend/src/main/resources/db/migration/V*__*.sql` | Create incrementally | Create schemas, owner-qualified references, revision and lifecycle state | Flyway schema history; never rewrite applied migrations |
| Profile: `profile/ProfileService.java`, `ProfileRepository.java`, `ProfileController.java`, `WorkRightsStatements.java` | Create | Read/edit facts and preferences; map explicit situation IDs to facts | `ProfileService.get`, `patch`, `applyWorkRightsStatement` |
| Jobs: `job/JobService.java`, `JobRepository.java`, `JobController.java`, `JobTextPolicy.java`, `JobExtractionService.java`, `SourceQuoteVerifier.java` | Create | Own Job text/structure and lifecycle; separate duplicate/sanitization, extraction, quote checking | `JobService.find`, `list`, `requirementsSnapshot`; job REST operations |
| Tracker: `tracker/ApplicationService.java`, `ApplicationRepository.java`, `ApplicationController.java`, `StatusActionService.java` | Create | Own attempts, references, deadline and status/history transactions | application REST operations; owner-scoped snapshot for export |
| CVs: `cv/CvService.java`, `CvRepository.java`, `CvController.java`, `CvFileStore.java`, `CvTextExtractor.java`, `CvDeletionService.java` | Create | Own versions and access; read/write file bytes; extract text locally; resume cleanup | `CvService.find`, `getSelectableVersion`, `withSuggestionAdmission`, `publishIfAvailable`; CV REST operations |
| Evidence: `evidence/EvidenceService.java`, `EvidenceRepository.java`, `EvidenceController.java`, `EvidenceSuggestionService.java` | Create | Own Evidence Items, review and confirmed-input revision; orchestrate suggestions under CV lifecycle guard | `EvidenceService.confirmedSnapshot`, `saveSuggestions`; evidence REST operations |
| Matching: `matching/EligibilityRules.java`, `ConditionRecognizer.java`, `PreferenceComparisons.java`, `MatchService.java`, `EvidenceFitService.java`, `MatchController.java` | Create | Compute local checks; publish revision-bound mappings; return the combined view | `MatchService.get(jobId)`, `EvidenceFitService.refresh(jobId, confirmation)`; match REST operations |
| Provider: `llm/LlmGateway.java`, `TaskProvider.java`, `ClaudeTaskProvider.java`, `DeepSeekTaskProvider.java` (T15-B), `LlmCallLog.java`, `backend/src/main/resources/llm/` | Create | Admit typed tasks, run bounded attempts, adapt the SDK, log metadata, store prompts/schemas | task methods `extractJob`, `suggestEvidence`, `mapRequirements`; `availability()` |
| Data controls: `workspace/WorkspaceDataController.java`, `WorkspaceExportService.java`, `WorkspacePurgeService.java` | Create | Coordinate owned snapshots, portable export and resumable delete-all through facades | export, purge and purge-status REST operations |
| Web shell: `frontend/package.json`, config/lockfiles, `frontend/src/app/`, `frontend/src/styles/tokens.css` | Create | Toolchain, routing and shell, style primitives | Vite app; feature routes and test/check scripts |
| Web contract and catalog: `frontend/src/api/{client.ts,schema.d.ts}`, `frontend/src/i18n/`, `frontend/scripts/check-catalogs.mjs` | Create | Serve typed same-origin requests; map codes to whole catalog messages; enforce catalog policy | typed `api`, `t(id, args)`, `npm run check:catalogs`; generated schema not hand-edited |
| Web features: `frontend/src/features/{jobs,applications,profile,matching,cvs,evidence,workspace-data}/` | Create | Render/edit each feature's public view and states without duplicating backend rules | Jobs home plus the six workspace screens and settings actions |
| Verification: `backend/src/test/`, `frontend/e2e/`, `fixtures/extraction/`, `README.md` | Create | Persistence/contract and browser verification, permission-safe eval fixtures, contributor/privacy instructions | `./mvnw verify`, `npm run check`, `npm run test:e2e`; opt-in evaluation instructions |
| Hygiene: [`.gitignore`](../../../.gitignore) | Modify (verified) | Ignore credentials and build/local data artifacts while preserving the prototype rule | no runtime surface |

**Dependency note:** `cv` owns lifecycle and offers a guarded callback/transaction; the CV-facing suggestion handler invokes `evidence` to call the gateway and write proposals. `evidence` receives the admitted text and typed provenance and never loads CV storage. CV deletion may ask `evidence` to remove unconfirmed CV-derived items. `tracker` uses `cv` and `job` public views. `matching` consumes `profile`, `job`, `evidence` and `llm`. `workspace` coordinates via facades and owns no feature's persistence.

### Blast radius and invariants

| Boundary | What can go wrong | Invariant / planned control |
|---|---|---|
| Current user, queries and migrations | Another Candidate's content or links leak; a partial write leaves status/history | Owner-scoped queries and `UNIQUE(user_id, id)` plus composite FKs for relational references. Validate non-FK references (e.g. fit citations) inside the guarded transaction. Foreign and missing references produce the same code/shape. No browser-supplied owner ID. Append migrations and exercise them against real PostgreSQL. |
| Approval, action replay and restart | New stale action overwrites history, or replay redoes it | Application status revision increments only on changes. Store successful action ID and canonical fingerprint with the event in the same transaction, for the lifetime of the Application. Retry lookup precedes stale and confirmation checks; a mismatched replay is a conflict. |
| CV bytes and purge | Pending content is served or recreated; crash leaks files | Commit pending before deleting content. Deny new content/admission immediately, clear default eligibility, resume idempotent cleanup at startup, and recheck lifecycle/epoch in the same transaction as publication. Coordinate local reads/download or export stream admission with deletion; already-admitted streams may be interrupted, but bytes already delivered cannot be recalled. Bound any read/export lease so deletion cannot wait indefinitely; never hold it across a provider response. |
| Match publication | Late answer overwrites a current result or appears fresh after edits | A monotonic `FitInputRevision` pair `(jobRequirementsRevision, confirmedEvidenceRevision)` and per-Job refresh sequence. Capture inputs and revisions atomically, release the lock before the provider round-trip, then publish only if revisions and latest admitted refresh sequence match. No provider work from invalidation or reads. |
| Provider boundary | Silent external transfer, hidden retries or sensitive logging | Explicit disclosed action and bound confirmation; adapter receives only task data. Gateway owns the retry budget; no HTTP/SDK layered retry. Call metadata only; no tool execution or automatic URL fetching. |
| Provider selection (Slice 3A) | The app tells the user their text goes to one provider while it goes to another; a provider alias is silently remapped; an unenforced schema lets bad output through | Provider name and model come from one active-provider setting, never a constant or a provider's echoed model. The confirmation check binds the active provider, so a token from another provider is rejected. Aliases of another provider's models fail at startup. The gateway's validation and bounded retry stay the only output guarantee. Exactly one adapter is constructed. |
| Shared API and catalog | API/frontend drift or hard-coded copy | Publish the same schema used for client generation; verify problem/enum/state payloads with real controllers. Enforce catalog use by static checks plus component tests of actual errors and text. |

## Public API handoff

All paths below are under `/api/v1`. JSON unless noted; UUIDs are opaque. Server-derived facts, origins, states and revisions are read-only. Normal validation returns `400` with field/code details; unavailable resources/references use `404 NOT_FOUND`; stale state, conflicting reuse and lost eligibility to act use coded `409` responses; files may return `413`/`415`; provider disabled/unavailable uses a typed `503` where the operation does not return a domain-level outcome. Errors use `application/problem+json` (`type`, `status`, `code`, optional structured fields); any required problem title is protocol metadata, never localized UI copy. Exact DTO property optionality, enum spellings and response examples are finalized in the owning type-2 task before implementation.

| Owner | Operations | Request/result contract |
|---|---|---|
| T1/T8; provider field extended by T14-B | `GET /openapi.yaml`, `GET /workspace` | OpenAPI artifact; workspace returns local storage indicator, `model: {available, provider, model?}` and disclosure version. No secret fields. |
| T4-B; extended by T7-B, T8 and T12-B | `POST /confirmations` | Local interactive confirmation for `{purpose, resourceId?, actionId, expectedRevision?, intent}` → short-lived opaque `confirmationToken`. Verify it against the current Candidate and exact action/resource/expected revision, including approved fields or disclosure data categories. Use a same-origin, CSRF-protected browser interaction session for issuance; do not issue tokens inside action services or expose a general approval-minting credential to future agents. This is an explicit local approval boundary, not authentication or proof of a human against an untrusted local process. Future agent access needs an authenticated approval issuer outside agent authority. |
| T3-B | `GET /jobs`, `POST /jobs`, `GET /jobs/{id}`, `PATCH /jobs/{id}`, `POST /jobs/duplicate-check` | Create from `{rawText?, sourceUrl?, fields?}`; preserve raw text. Return possible duplicates as owner-scoped warnings; no automatic merge or fetch. Patch structured fields/conditions only. |
| T4-B; extended by T11-B | `DELETE /jobs/{id}` | Confirmed removal refuses if there are Applications and removes dependent match data otherwise (T11-B adds its cleanup). |
| T4-B; extended by T7-B | `GET /applications`, `POST /applications`, `GET /applications/{id}`, `PATCH /applications/{id}` | List with `status` filter and deadline sort; `create({jobId, deadline?, notes?, submittedCvVersionId?})` → initially `saved`. Patch attempt-specific attributes and allow explicit pin correction when recording what was actually submitted. Status and its revision cannot be patched here. `JobSummary` remains live. CV reference support lands in T7-B. |
| T4-B | `POST /applications/{id}/status-actions`, `GET /applications/{id}/events` | `{actionId, expectedStatusRevision, toStatus, note?, confirmationToken?}` → `{actionId, eventId, replayed, currentStatus, statusRevision}`. Bind `applied` approval to the intent. `STATUS_STALE` carries current status/revision with no write; distinct reuse of an action ID is `ACTION_ID_CONFLICT`. Same-status no-op appends no event; creation is not a transition from an invented prior status. |
| T5-B | `GET /profile`, `PATCH /profile`, `POST /profile/work-rights-statement` | Model-free facts/preferences. Omitted patch fields are unchanged; explicit null/“Not sure” clears a fact. Structured dates carry precision and completed/expected separately. `{statementId}` applies only the published whole-message fact mapping. |
| T6-B; extended by T11-B | `GET /jobs/{id}/match`, `POST /jobs/{id}/match/evidence-fit` | `MatchView`: `eligibility[]`, `preferences[]`, `fit` (`not_run`, `current`, `stale`, `unable_to_assess`), version/basis data and per-requirement mappings. GET computes deterministic results locally. POST `{actionId, confirmationToken}` only; obsolete response returns `FIT_INPUTS_CHANGED` (or superseded if a newer request won), never the obsolete mappings as current. Job list adds derived summaries, not a fit score. |
| T7-B | `GET /cv-versions`, `POST /cv-versions`, `GET /cv-versions/{id}`, `PATCH /cv-versions/{id}`, `GET /cv-versions/{id}/content`, `PUT /cv-versions/default`, `DELETE /cv-versions/{id}` | Multipart `{file, label?, parentVersionId?}` → `CvVersion` including extraction and lifecycle codes. PATCH label/archive state, PUT `{cvVersionId: id|null}`, GET binary only when available. Confirmed DELETE takes the action ID and token in headers (also used for Job removal), not a DELETE body, and returns `202` pending. Default suggests an active version; it never pins a CV automatically. Archived content is retained, and an archived version can be explicitly recorded as the CV actually submitted; pending/deleted versions cannot be newly pinned. Poll resource/list for lifecycle completion. |
| T9-B | `GET /evidence`, `GET /evidence/{id}`, `POST /evidence`, `PATCH /evidence/{id}`, `POST /evidence/{id}/review`, `POST /cv-versions/{id}/evidence-suggestions` | Manual create is explicit evidence approval; suggestions begin `suggested`. `review({decision, edits?})` supports confirm/edit-and-confirm, reject, and explicit withdrawal from Confirmed Evidence. Provider action requires `{actionId, confirmationToken}` and only publishes if CV and owner state are still valid. |
| T10-B | `POST /jobs/{id}/extraction` | `{actionId, confirmationToken}` → updated job view with review state, field origins, quotes and verifiable spans. Never accepts model input directly from the client or overwrites Candidate edits. Failure leaves the saved Job available (`needs_review`). |
| T12-B | `GET /workspace/export`, `POST /workspace/delete-all`, `GET /workspace/delete-all` | Local ZIP attachment; delete-all takes `{actionId, confirmationToken}` → `202` pending, status recoverable after restart. Pending gate refuses new writes and content reads. When complete, `/workspace` again exposes the empty local workspace; no user data or export staging survives in active app storage. |

### Shared execution contracts

- **Ownership and concurrency.** Use short owner-guarded DB transactions for mutable snapshots, revisions and publication, with a per-Candidate coordination row in this single-process deployment. Gate CV reads and file streaming against deletion/purge separately and bound their lifetime. Retry, file cleanup and network calls do not keep a database transaction open. Record a workspace generation/epoch so responses from before delete-all cannot recreate data or log rows in a reset workspace. Database constraints backstop service checks; respond without disclosing ownership. Test failure, rollback and interleavings against PostgreSQL, not repository mocks alone.
- **Immutable sources and correction.** `rawText` is immutable after save; text-derived copies serve duplicate detection and outbound sanitization only. Store origin/review state per Job field. Extraction merges under the current Job guard without overwriting manual/user-edited fields, including edits during the call. Evidence Item confirmation is independent of CV content; pending and deleted CV references never expose hidden bytes or extracted text.
- **Provider action.** Admission binds Candidate, purpose, target, action ID and disclosure to a local explicit request. `extractJob` takes sanitized Job text only; `suggestEvidence` takes extracted CV text only; `mapRequirements` takes requirement IDs/text and confirmed Evidence Item IDs and needed attributes only. No Profile, unrelated records, URLs to fetch, or files. Default is initial attempt plus at most two retries within the action budget; recheck lifecycle before new dispatch/retry. Reserve the action ID per Candidate and purpose before outbound work; replay of that action returns its recorded disposition or an in-progress code without a second outbound action. On restart, abandon interrupted reservations without resending; a deliberate retry after a terminal or interrupted result uses a fresh action ID and confirmation. Persist call metadata per attempt (including discarded replies unless the workspace epoch was purged). Treat refusal/truncation/schema failures as non-usable results. No raw provider request/response logging. Any provider-side fallback must stay within the disclosed provider, configured budget and logged outcome; no alternate provider without new disclosure.
- **Freshness.** Compare the actual provider-facing Job Requirements and Confirmed Evidence snapshots: change any sent attribute or membership and its relevant revision advances; unrelated note/preferences edits do not stale Evidence Fit. Preserve enough published metadata to label a previous result stale without presenting it as current support. Eligibility and Preference Match are live projections; GET evaluates with injected `Clock` (Hong Kong date) and must not return a prior-day fallback as current. Profile or Job updates invalidate/refetch affected UI views; crossing HK midnight also refreshes a visible fallback assessment without a provider action.
- **Lifecycle.** CV cleanup first ensures no new read, selection, export or provider admission, then removes original and extracted text and drops unconfirmed CV-derived items. Missing file is an idempotent success; an I/O error leaves pending. Keep pinned references and independently confirmed items, and detach parent links from the deleted marker. Before a reply inserts suggestions, test CV availability and publish in the same guarded transaction; an already-admitted call may finish, but its late reply cannot write. Apply the same barrier to account-wide data deletion, which also removes markers and partial uploads according to the storage ownership layout.

## Delivery and subtasks

Approval of this plan comes first. For `Plan mode: high`, use **planning-subtasks** in Plan mode and get the type-2 plan approved. For `medium`, investigate only the named uncertainty and write a type-2 plan if it still needs resolution. `skip` means this handoff is ready. For `TDD suitable: yes` and the testable part of `partial`, use strict RED/GREEN per behavior; a failing scoped test precedes production for that behavior. The commands below are planned entrypoints: run Maven from `backend` and npm from `frontend`; `./mvnw` has a `mvnw.cmd` equivalent.

**Focus and order.** Backend tasks own service rules, persistence, API schemas and HTTP contract tests. Frontend tasks own generated clients, browser interaction, accessible catalog copy and component tests; they consume API results rather than reimplementing business rules. Use agreed success/failure fixtures to start compatible UI work in parallel where useful; `Blocked by` lists contracts that must land before the dependent task can be marked done, not a requirement to finish the entire backend lane first. Check each slice's **Exit** using the browser against the real application backend (fake only the external model provider where specified). A passing backend or frontend task alone does not close the slice.

**IDs.** Unsplit T1, T2 and T8 retain their IDs. `Tn-B` and `Tn-F` replace a formerly mixed `Tn` with independently testable API and browser outcomes; `T13-B` and `T13-F` split release verification by operator and browser evidence. Only the replacement IDs are active. T14-B, T15-B and T14-F (Slice 3A, added 2026-12-15) follow the same pattern; the slice sits between Slice 3 and Slice 4 to avoid renumbering.

### Slice 1 — Save a Job and track an Application without a model

**Exit:** From a clean Compose workspace with no key, the browser saves a pasted Job, offers but does not enforce a duplicate, creates two attempts, records a direct move to Applied with approval, and shows truthful history. Another tab sees the corrected Job and cannot apply a new status action from its stale view. No provider calls are made.

#### Backend

##### T1 — Local workspace and ownership foundation

- [x] **Do:** Bootstrap the backend, PostgreSQL/Flyway, loopback Compose and shared HTTP/ownership seams; publish the first OpenAPI artifact and workspace status.
- **Consumes:** Spec §§5–6 and shared execution contracts above.
- **Produces:** `CurrentUser.userId()`, stable local user seed, `OwnerWorkGate`, coded Problem Details and `/workspace`/`/openapi.yaml`. Maven and Testcontainers harness; same-origin static asset packaging and route fallback contract for T2, with backend-only startup before assets exist.
- **Acceptance:** Fresh boot and restart reuse one default user; changing only the test identity seam resolves a second identity. Owned queries do not use a default-user constant. Workspace boots without provider credentials. Contract errors have machine codes and no domain display copy. PostgreSQL and CV storage are not exposed to the host network; credentials are excluded from git and logs.
- **Blocked by:** —
- **Plan mode:** high
- **TDD suitable:** partial — test identity resolution, bootstrap invariant and HTTP behavior; verify static tooling/Compose wiring separately.
- **Verification:** `./mvnw verify` with real PostgreSQL; from repo root, `docker compose config --quiet` and backend-only boot smoke.

##### T3-B — Job intake, storage and correction API

- [x] **Do:** Implement model-free paste, manual entry, duplicate checks and structured correction in the Job module.
- **Consumes:** T1 ownership, error and OpenAPI conventions.
- **Produces:** `JobService.find/list/requirementsSnapshot`, `JobSummary`, stable requirement IDs, raw/sanitized views and field origins; Job list/create/read/patch/duplicate-check contracts. Confirmed removal is exposed in T4-B once approvals and Application references exist.
- **Acceptance:** Original EN/ZH text and line breaks round-trip unchanged. Source links are not fetched. An owner-scoped normalized duplicate warns without blocking creation or exposing another Candidate's Job. Recognized apparent model instructions and control/zero-width characters are excluded from the outbound copy, not raw text. Partial manual fields remain editable and no save, paste or edit calls a provider.
- **Blocked by:** T1
- **Plan mode:** medium — define text normalization and original spans for sanitization warnings.
- **TDD suitable:** yes
- **Verification:** `./mvnw verify`; PostgreSQL and HTTP contract tests for UTF-8 round-trip, two Candidates, duplicate warning and manual correction.

##### T4-B — Application tracker, approvals and replay-safe history API

- [x] **Do:** Persist independent Application attempts and implement backend-verified status actions and guarded Job removal.
- **Consumes:** T3-B `JobSummary` and Job references; T1 transaction and ownership seams.
- **Produces:** Application endpoints, `StatusActionResult`, append-only events, `ActionConfirmation` issue/verify contract and confirmed `DELETE /jobs/{id}` with `JOB_HAS_APPLICATIONS` protection.
- **Acceptance:** Jobs can exist without Applications and support several attempts; views use current Job fields. Filtering and deadline sort work; missing submitted CV is representable. Direct moves and corrections record actual from/to, time and note. Invalid Applied confirmation does not write. Lost response → later transition → retry reports the current status without a new event or confirmation. New stale actions (including after a change away and back), changed replay payloads, foreign references and forced history failures make no partial writes. Concurrent duplicates produce one event. Confirmed Job removal blocks when an Application exists, makes no provider call, and treats missing/foreign Jobs identically.
- **Blocked by:** T3-B
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with PostgreSQL rollback, concurrency, approval and API contract tests.

#### Frontend

##### T2 — Browser shell, generated client and translation checks

- [x] **Do:** Build the same-origin React shell with navigation, local/model status, reusable states, locale/message formatting and automated catalog checks.
- **Consumes:** T1 static-asset, workspace and error contracts and published OpenAPI artifact; UI brief §§1.1–1.5.
- **Produces:** React build assets, typed same-origin `api`, translation helpers, feature mount points and npm scripts `generate:api`, `check:catalogs`, `check`, `test` and `test:e2e`.
- **Acceptance:** Client generation is reproducible and drift checked. Catalog checks catch missing keys, invalid ICU and uncataloged visible or accessible strings, with positive and negative fixtures. English fallback stays client-side and leaves original text alone; long messages, pseudo-locale and CJK content remain readable. Model status is accurate and the bottom-right stays empty. First-run disclosure says where data is stored, what optional model actions send and why local deletion cannot govern provider retention; dismissal does not gate Job entry.
- **Blocked by:** T1
- **Plan mode:** medium — settle JSX/accessible-attribute, message ID and placeholder enforcement.
- **TDD suitable:** partial — test localization, catalog guards and state rendering; verify visual quality and static scaffolding separately.
- **Verification:** `npm run check`, `npm test`; boot with the frontend built, check same-origin navigation, keyboard use and narrow screens.

##### T3-F — Jobs home and Job editor

- [x] **Do:** Deliver the Jobs home and Job detail for paste, manual entry, duplicate warning, correction and confirmed removal.
- **Consumes:** T2 shell, catalog and generated client; T3-B Job DTOs and duplicate-check contract; T4-B confirmation, removal and conflict codes.
- **Produces:** Job list/detail routes and field editor, with Job detail mount points for match and extraction views.
- **Acceptance:** A Candidate can paste unchanged text or save incomplete manual fields, open an offered duplicate or continue creating a new Job, and correct fields beside the original. Source links are not fetched or previewed automatically. Removal explains the consequence before confirmation; cancellation does not delete and linked Applications yield a cataloged explanation. No model action is triggered in these flows.
- **Blocked by:** T2, T3-B, T4-B
- **Plan mode:** medium — settle the duplicate warning and continue/create interaction without losing the draft.
- **TDD suitable:** partial — test form and action behavior; verify layout and original-text readability manually.
- **Verification:** `npm test` for create/edit/remove states; browser smoke with UTF-8 paste and manual add against the Job API.

##### T4-F — Application list, detail and history

- [x] **Do:** Deliver attempt creation and status/history interactions without assuming a fixed progression.
- **Consumes:** T2 shell/client/catalog; T4-B Application, event and approval contracts.
- **Produces:** Application list/detail routes, status-action UI and a submitted-CV mount point for T7-F.
- **Acceptance:** Create distinct attempts for the same Job, see current corrected fields, filter and sort, and highlight overdue/upcoming deadlines without notifications. Show actual previous/new status, time and note; direct moves and correction events are visible. Applied requires explicit confirmation. A stale action refreshes the current view and requires deliberate resubmission; an acknowledged retry is not a second event. Show unknown submitted CV until one is pinned in Slice 3.
- **Blocked by:** T2, T4-B
- **Plan mode:** medium — settle client handling of stale-view resubmission versus retry of the same action ID.
- **TDD suitable:** partial — test create, status/retry and history behavior; verify UI presentation separately.
- **Verification:** `npm test`; verify create, stale action and replay behavior in the browser against tracker API fixtures.

### Slice 2 — Explain Eligibility and Preference Match locally

**Exit:** In the no-model browser, use a representative HK graduate Job and edit Candidate facts. See advisory pass/conflict/unknown with a visible basis and a named graduation reference date, separate preferences, and an unchanged ability to track the Application. Verify an assessment-date fallback across HK midnight in integration tests.

#### Backend

##### T5-B — Candidate Profile and self-reporting API

- [x] **Do:** Persist independently optional Candidate facts and preferences, including explicit situation shortcuts.
- **Consumes:** T1 ownership and coded errors; [ADR-0003](../../adr/0003-separate-advisory-eligibility-from-preferences.md).
- **Produces:** `ProfileService.get/patch/applyWorkRightsStatement`, typed Profile snapshot and statement-ID-to-facts truth table for three HK work-rights facts, date precision/status, experience months, language levels and preferences.
- **Acceptance:** Omission preserves the field, explicit null clears it, and zero months is known. Residency or visa notes alone never set Work Permission or Sponsorship to Start. Each statement records only facts it states; test explicit clears separately. Expected dates never become completed through elapsed time. No CV inference, Career Stage, Profile completion requirement or provider call.
- **Blocked by:** T1
- **Plan mode:** medium — pin the statement truth table and omission/explicit-clear semantics.
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with statement truth-table, ownership and API tests.

##### T6-B — Deterministic Eligibility and Preference Match API

- [x] **Do:** Evaluate and expose versioned rule results, separate Preference Match and Job-list summaries.
- **Consumes:** T3-B original Job and typed conditions, T5-B Profile snapshot, initial rules above.
- **Produces:** `MatchService.get(jobId)`, `ConditionRecognizer`, coded reasons, comparison values, source and reference date/basis, plus deterministic Job-list summaries. T10-B feeds verified extracted conditions into the same recognizer; T11-B adds fit to `MatchView`.
- **Acceptance:** Cover the positive cases and near misses in the rule table: restricted permission, future sponsorship, missing/incomparable language, newer master's vs older bachelor's with or without required level, allowed or forbidden expected dates, unknown event date, HK midnight, month-only straddling, inclusive cap and incomparable scope. Job or Profile edits and date rollover update local results without provider I/O. Preference comparisons and all advisory results leave tracker actions available.
- **Blocked by:** T3-B, T5-B
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with an injected HK clock, rule fixtures and HTTP contract tests.

#### Frontend

##### T5-F — Candidate Profile forms and situation statements

- [x] **Do:** Render optional HK work facts, education, experience, languages and preferences as separate editable sections.
- **Consumes:** T5-B Profile and statement contracts; T2 catalog and shell.
- **Produces:** Profile route, cataloged whole-message situation statements and reusable fact inputs for in-place answers on a Job.
- **Acceptance:** Not sure clears a fact, blank differs from zero, and residency cannot silently fill the other work facts. Each shortcut's wording matches the server truth table; an unstated fact is prompted for rather than inferred. Visa, expiry and restriction notes are visibly outside Eligibility; expected and completed are distinct. The workspace remains usable with an incomplete Profile.
- **Blocked by:** T2, T5-B
- **Plan mode:** medium — settle reusable handling of an unanswered fact versus an explicitly cleared one.
- **TDD suitable:** partial — test form and statement interactions; review wording/layout manually.
- **Verification:** `npm test`; exercise each situation statement and separate answer in the Profile screen.

##### T6-F — Advisory assessment views and in-place answers

- [x] **Do:** Render Job-list summaries and separate Eligibility and Preference Match sections in Job detail, with supported answers editable in place.
- **Consumes:** T6-B `MatchView` and reason/summary codes, T5-F reusable fact inputs and Profile mutation, T3-F Job views.
- **Produces:** Local assessment panels and view invalidation/refetch on Job/Profile edits and HK date rollover; Evidence Fit mount point for T11-F.
- **Acceptance:** Display advisory pass/conflict/unknown, basis, quote and reference date when supplied, and preference match/mismatch/unknown separately. Resolving an Unknown via the Profile API refreshes the view without provider I/O. A visible assessment refreshes at HK rollover and never gates an Application or recomputes Eligibility in React.
- **Blocked by:** T3-F, T5-F, T6-B
- **Plan mode:** medium — settle client refresh at HK midnight alongside ordinary cache invalidation.
- **TDD suitable:** partial — test coded states, inline updates and refresh; review advisory presentation manually.
- **Verification:** `npm test`; demonstrate the no-model browser exit for Slice 2.

### Slice 3 — Manage CV Versions and approve Evidence Items

**Exit:** With the test provider, upload a supported CV (no call), explicitly request suggestions, edit and confirm one, and pin the actual submitted CV to an attempt. Delete that CV with confirmation, interrupt cleanup and restart: bytes stay inaccessible, a history marker survives, and Confirmed Evidence remains. With no provider, manual evidence entry and local CV/archive operations still work.

#### Backend

##### T7-B — CV lifecycle, storage and submitted-version reference

- [x] **Do:** Store and parse uploads locally, expose lifecycle actions and enforce submitted-version references in the tracker.
- **Consumes:** T1 owner gate and storage deployment; T4-B Application and approval contracts.
- **Produces:** `CvFileStore`, `CvTextExtractor`, CV version APIs, Application submitted-version field, `withSuggestionAdmission`, `publishIfAvailable` and cleanup hook for T9-B.
- **Acceptance:** PDF/DOC/DOCX preserve byte content; reject unsupported/oversize files, bound parser resources/temp files and retain low/no-text uploads with a coded extraction state. File content is immutable; label/default/archive actions remain separate, and a default change does not alter a pin. CV parent and Application pin references enforce ownership. Confirmed deletion persists pending immediately, blocks new reads/selection, resumes after interruption and marks deleted only when bytes and extracted text are gone. Upload and metadata edits make no provider call.
- **Blocked by:** T4-B
- **Plan mode:** high
- **TDD suitable:** partial — test parsing, ownership and restart behavior; verify Compose volume wiring separately.
- **Verification:** `./mvnw verify` with filesystem faults and two Candidates; Compose restart with a pending CV and pinned Application.

##### T8 — Task-shaped, explicitly authorized provider gateway

- [x] **Do:** Deliver the shared model gateway, metadata-only call tracing, bounded retries and the Claude adapter behind a fake provider seam.
- **Consumes:** T1 workspace codes and owner epoch, T4-B confirmation issuer/verifier; provider decision above.
- **Produces:** `LlmGateway.extractJob`, `suggestEvidence`, `mapRequirements`; typed input/output/error and `availability()`; per-attempt log DTO and versioned prompts/schemas. Task callers still own domain validation/publication.
- **Acceptance:** No key disables model actions without a connection attempt; enabled adapter uses only configured credentials/model. Reject missing/mismatched confirmation or disallowed retry, and never log content, secrets or provider error bodies. Verify first attempt, bounded invalid/retryable failures, timeout, refusal/truncation, schema handling and metadata for every attempt using fake/recorded responses and a local SDK transport fixture. Use only the task-specific minimized payload. Prompts ask for English notes, treat inputs as untrusted data, and never request executable actions.
- **Blocked by:** T4-B
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with no live requests and the production SDK exercised against a local fixture; verify no outbound provider call in no-key mode.

##### T9-B — Evidence review API and deletion-safe suggestions

- [x] **Do:** Persist manual Evidence Items and review transitions; publish CV suggestions only inside the CV lifecycle guard.
- **Consumes:** T7-B eligible text snapshot, publication guard and cleanup hook; T8 `suggestEvidence`.
- **Produces:** Evidence CRUD/review operations from the API table, CV suggestion endpoint, `EvidenceService.confirmedSnapshot()` → `{revision, items}` and CV-derived Evidence cleanup.
- **Acceptance:** Only an authorized action sends admitted extracted text, not a file or unrelated data. Low/no text does not dispatch. Suggested Items never enter fit; confirm/edit-and-confirm/reject/withdraw are explicit and owner scoped. Confirmed Evidence survives deletion; unconfirmed CV-derived Items are not exposed while pending. Late replies cannot create suggestions or start a new attempt after the gate closes. Confirmed revision increments only when a fit input changes; provider failure cannot create Confirmed Evidence.
- **Blocked by:** T7-B, T8
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with API, blocked fake replies and CV deletion/cleanup interleavings.

#### Frontend

##### T7-F — CV Versions and submitted-CV picker

- [x] **Do:** Build the CV Versions screen and allow the Candidate to record the CV actually submitted on an Application.
- **Consumes:** T7-B CV and submitted-version DTOs, T4-B approval contract through the generated client, T4-F submitted-CV mount point.
- **Produces:** CV upload/list/detail actions, submitted-CV picker and a CV detail mount point for T9-F suggestions.
- **Acceptance:** Upload, label, default and archive are distinct from permanent deletion; a default is only a suggestion. Show low/no-text guidance toward manual Evidence; pending and deleted markers differ, and unavailable content cannot be opened or newly pinned. Permanent deletion explains content loss before asking for confirmation. A pinned deleted CV still appears in history; changing the default does not change the pin.
- **Blocked by:** T4-F, T7-B
- **Plan mode:** medium — settle polling/refresh when CV deletion changes pending to deleted while the tracker is open.
- **TDD suitable:** partial — test picker, upload and lifecycle states; check visual styling and destructive-action copy manually.
- **Verification:** `npm test`; browser check for upload, CV pin, default change and pending/deleted display against the CV API.

##### T9-F — Evidence Library and explicit suggestion flow

- [x] **Do:** Deliver manual entry and review/withdrawal in the Evidence Library, and disclosed suggestion actions from a CV.
- **Consumes:** T7-F CV mount point, T9-B review/suggestion and lifecycle outcomes, T2 workspace availability and catalog.
- **Produces:** Evidence list/detail routes and review UI, including route to confirmed Items from T11-F; CV suggestion disclosure/action.
- **Acceptance:** Manual entry works with no model. Suggestion requires explicit consent showing destination and payload categories; upload alone does not call the endpoint. Show Suggested vs Confirmed and provenance; the Candidate can confirm, edit and confirm, reject or withdraw. A deletion-discarded reply shows no new Item; Confirmed Evidence remains accessible independently of the CV.
- **Blocked by:** T7-F, T9-B
- **Plan mode:** medium — settle keeping review position as suggestions are confirmed or rejected.
- **TDD suitable:** partial — test review, disclosure and result states; check ergonomics and wording manually.
- **Verification:** `npm test`; demonstrate the fake-provider and no-model browser exits for Slice 3.

### Slice 3A — Select the model provider (Claude default, DeepSeek for development)

**Why here.** Slice 4 is the first slice whose prompts need many real-model runs to tune. DeepSeek is far cheaper per call, so the provider switch lands first. Slice 4's fake-provider exits do not depend on it; only the tuning does. Spec section 7.7 (amended 2026-12-15) is the behavior source.

**Exit:** With `NEXTORA_LLM_PROVIDER` unset, behavior is exactly as after Slice 3 (Anthropic, same disclosure, no regressions). With `deepseek` and a loopback fixture in place of DeepSeek, the browser disclosure names DeepSeek and its model before any send. All three tasks complete through the DeepSeek adapter. An approval granted under Anthropic is rejected under DeepSeek. No live provider call is made in verification, and no provider is called until the user takes an explicit action.

#### Backend

##### T14-B — Single-sourced provider identity and startup selection

- [x] **Do:** Replace the hard-coded `Anthropic` constant and single-provider configuration with an active-provider setting that selects the adapter at startup and supplies the provider name, model and availability everywhere they are shown, checked or logged.
- **Consumes:** T8 gateway, `ProviderDisclosure`, intent fingerprint and `GET /workspace`; T4-B confirmation verifier.
- **Produces:** `NEXTORA_LLM_PROVIDER` (`anthropic` default, or `deepseek`); per-provider `ANTHROPIC_API_KEY`/`ANTHROPIC_MODEL` and `DEEPSEEK_API_KEY`/`DEEPSEEK_MODEL`; one active-provider object that disclosure, status, confirmation check, gateway logging and adapter selection all read; updated `.env.example`, `compose.yaml` and the README configuration table.
- **Acceptance:** An unset setting behaves as today, and the existing Anthropic tests pass unchanged. An unrecognized value fails startup with a clear message, with no silent fallback. Only the active provider's key enables model actions; the other provider's key is ignored. A missing key for the active provider leaves no-model mode with no connection attempt. `/workspace` status, the disclosure and the call log all report the active provider and model. The confirmation check accepts only the active provider and model, so a token issued under one provider is rejected under the other. A model name that is an alias of another provider is rejected at startup (a `claude*` name under `deepseek`, since DeepSeek would silently remap it). The model name that provider reports back is never used as identity. The inactive adapter is never constructed.
- **Blocked by:** T8
- **Plan mode:** high — settle (a) whether the disclosure version must change when the provider changes, given that provider and model are already in the bound intent; (b) the default DeepSeek model ID, which must be read from DeepSeek's current docs at implementation time and not assumed; (c) how the active provider is injected without making the gateway depend on a concrete adapter.
- **TDD suitable:** yes
- **Verification:** `./mvnw verify`, including Spring context tests per setting value (default, `deepseek`, invalid, missing key) and a cross-provider token-rejection test.

##### T15-B — DeepSeek task provider

- [x] **Do:** Add a `TaskProvider` for DeepSeek behind the existing seam, with no change to the gateway's retry, validation or consent rules.
- **Consumes:** T14-B active provider; `TaskTemplates` schemas and system prompts; the T8 failure taxonomy.
- **Produces:** `DeepSeekTaskProvider`, schema-in-prompt rendering used only by this adapter, and a loopback fixture test class modeled on `ClaudeTaskProviderTest`.
- **Acceptance:** The adapter uses a fixed HTTPS DeepSeek base URL, with no proxy, no redirects, no SDK-level retries and a one-shot request body, as the Claude adapter does. Loopback is allowed only through a test factory. Thinking is turned off in the request. The schema is stated in the prompt and the model is told to return JSON only, because DeepSeek ignores `output_config.format`. Stop reasons map as in the Claude adapter: refusal to `REFUSAL`, max tokens to `TRUNCATED`, anything else not an end of turn to `INVALID_OUTPUT`. A blank or non-text reply is `INVALID_OUTPUT`. HTTP statuses and `Retry-After` map as for Claude. Token counts come from the reply's usage; any cache-read tokens are counted as input. A schema-violating reply is retried at most twice by the gateway and then fails, proving `TaskTemplates.decode` is still the only validity guarantee. Prompt version stays `v1` unless the system prompt text changes. No content, key or provider error body is logged.
- **Blocked by:** T14-B
- **Plan mode:** high — settle (a) reusing the Anthropic SDK against DeepSeek's Anthropic-compatible endpoint versus a separate client for the OpenAI-style `json_object` mode, which guarantees JSON but not the schema (recommendation: the former, so no new dependency and one error mapping); (b) whether to share transport code with `ClaudeTaskProvider` or keep two independent adapters, given the Claude adapter's recent hardening; (c) how to check that SDK parameters DeepSeek ignores, such as `output_config.format` and `top_k`, cannot make a request fail.
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with the production SDK against a local fixture; no live request. An opt-in live smoke on one synthetic Job is a separate, authorized-only step outside normal verification, because it sends text to DeepSeek.

#### Frontend

##### T14-F — Active provider shown in status and disclosures

- [x] **Do:** Confirm the status line, per-action disclosures and confirmation intent show the provider and model reported by `/workspace`, and make the tests provider-neutral.
- **Consumes:** T14-B workspace status and intent contract; T2 catalog; T9-F disclosure.
- **Produces:** Tests and, only if needed, small fixes. No new screen.
- **Acceptance:** With the status reporting DeepSeek, the status line, the suggestion disclosure and the intent sent with the grant all say DeepSeek and its model. No catalog message or component hard-codes a provider name. Existing Anthropic expectations are parameterized, not deleted.
- **Blocked by:** T14-B
- **Plan mode:** skip
- **TDD suitable:** partial — test the displayed and sent provider; manually check wording.
- **Verification:** `npm run check`, `npm test`, and the fake-provider browser exit run against both provider settings.

### Slice 4 — Review extracted Job fields and see Evidence Fit

**Exit:** In the fake-provider workspace, explicitly extract a mixed-language Job, follow a verified quote, correct a field, and request a requirement-by-requirement fit mapping. Invalid evidence becomes Unable to assess. An input edit stales a previous result; a late reply never replaces a newer one or causes another call.

#### Backend

##### T10-B — Explicit extraction, quote verification and safe merge API

- [x] **Do:** Extract structured fields on request and verify original-source quotes before merging a result into the saved Job.
- **Consumes:** T3-B Job text and field origins, T6-B recognizer, T8 `extractJob` and representative fixtures above.
- **Produces:** Extraction endpoint, `SourceQuoteVerifier` and review DTO with `origin`, verification state and original-text span when verified.
- **Acceptance:** Only the extraction action sends sanitized Job text. Distinguish Poster from Hiring Company when supported, unknown otherwise. Non-verbatim or unsupported/contradictory quotes cannot establish extracted Eligibility. Return valid original spans for mixed scripts, punctuation and repeated quotations. Never overwrite manual or user-corrected fields, including in-flight edits. Exhausted retries leave the Job available for manual review; Applications still use corrected Job fields.
- **Blocked by:** T3-B, T6-B, T8
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` against representative EN/Traditional Chinese/mixed fixtures, fake responses and in-flight edits; no live run until authorized.

##### T11-B — Evidence Fit API and revision-safe publication

- [x] **Do:** Map Job Requirements to Confirmed Evidence on request; validate citations and publish only current results.
- **Consumes:** T3-B Job Requirements snapshot, T6-B `MatchView`, T9-B Confirmed Evidence revision, T8 `mapRequirements` and T4-B Job removal. Manual and extracted Requirements use the same contract.
- **Produces:** Fit refresh endpoint and requirement-level states, stored fit and attempt metadata keyed by `FitInputRevision` and refresh sequence, and atomic fit cleanup on Job removal.
- **Acceptance:** Assess Candidate evidence, not a CV. Direct/transferable require valid cited IDs; missing inputs/rows, provider failure or invalid/foreign/unconfirmed citations cannot fabricate `none`. A relevant edit stales results without a provider call. Evidence withdrawal/edit or a requirement change mid-flight discards obsolete output and retains only call metadata. Overlapping requests on the same revision cannot let an older result replace the newer admitted result. Local assessment remains available, and the API never exposes a score, band or suitability percentage. A factual percentage is allowed only in a verified quotation from the row's cited Confirmed Evidence.
- **Blocked by:** T3-B, T4-B, T6-B, T8, T9-B
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with blocked fake replies, concurrent PostgreSQL writes and API result-state tests.

#### Frontend

##### T10-F — Job extraction disclosure and original-source review

- [x] **Do:** Add the explicit extraction action, review codes and verified highlights to the Job editor.
- **Consumes:** T3-F Job views, T10-B extraction/review DTOs and T2 workspace availability/catalog.
- **Produces:** Disclosed extract action, field origin and review states, and original-text highlighting based on server-verified spans.
- **Acceptance:** Pasting/saving never starts extraction. The action shows destination and data categories before sending, is disabled when unavailable and shows progress/failure without blocking manual correction. Show Poster/Hiring Company and field origins correctly. Mixed scripts and punctuation highlight the intended span with unchanged original text; unverified quotes never get a highlight.
- **Blocked by:** T3-F, T10-B
- **Plan mode:** medium — settle highlighting of server offsets across mixed-script text and accessible navigation to the source span.
- **TDD suitable:** partial — test actions and span mapping; manually verify source review and accessibility.
- **Verification:** `npm test`; run mixed-language Job extraction and manual-correction smoke against the fake-provider backend.

##### T11-F — Evidence Fit mappings, stale results and refresh

- [x] **Do:** Render requirement-level support and citations, with an explicitly disclosed refresh and clear stale/unavailable states.
- **Consumes:** T11-B fit endpoint and states, T6-F assessment mount point, T9-F Evidence detail routes.
- **Produces:** Job detail fit panel, citation navigation and explicit refresh using the generated client.
- **Acceptance:** Keep fit separate from Eligibility and preferences. Distinguish `none` from `unable_to_assess`, not-run, in-progress and stale; a previous result is never presented as current support. An edit/refetch or superseded reply does not start another provider call. Refresh is an explicit action that says what goes to whom; valid citations open the Evidence Item. Never display a score, band or suitability percentage. Allow a factual percentage only in a verified quotation from the row's cited Confirmed Evidence.
- **Blocked by:** T6-F, T9-F, T11-B
- **Plan mode:** medium — settle overlapping UI refresh responses and stale-view reconciliation.
- **TDD suitable:** partial — test states, explicit refresh and citation navigation; manually verify scanning and layout.
- **Verification:** `npm test`; browser check fit states and citation navigation from manually entered Job Requirements using the fake-provider backend.

### Slice 5 — Data controls and release verification

**Exit:** A fresh local checkout starts with one Compose command after documented setup. A synthetic Candidate completes the full flow, exports valid JSON and the unchanged available CV files, and can delete all local Candidate data. Repeat the no-model flow without external requests and verify restart recovery without a live key.

#### Backend

##### T12-B — Portable export and recoverable delete-all API

- [x] **Do:** Implement owner-scoped ZIP export and explicitly approved, restart-safe deletion of all local Candidate data.
- **Consumes:** T1 workspace epoch, T4-B approval, T7-B file access and cleanup, and backend domain snapshots and lifecycle contracts from the earlier slices.
- **Produces:** ZIP v1, export/delete-all/status operations, owner-wide purge gate and startup recovery. Export uses stable resource IDs, JSON and available CV bytes; there is no restore endpoint.
- **Acceptance:** Export only the current Candidate's records, metadata and minimal markers. No pending CV files/text, secrets, staging artifacts or provider bodies. A download started after deletion acceptance excludes pending content; test and bound already-admitted streams. Delete-all verifies intent, closes reads/writes and provider admission, resumes after interruption, and clears database records, app-managed files, logs, markers and temporary exports/uploads. Old replies cannot recreate rows or call logs. Another Candidate is untouched and the local workspace can be reused without redeployment.
- **Blocked by:** T10-B, T11-B
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with archive-content, isolation, export/delete race and restart tests.

##### T13-B — Backend release verification and operator runbook

- [x] **Do:** Verify reproducible Compose startup, backend release checks and operator instructions; do not add runtime behavior in this task.
- **Consumes:** T1 Compose/backend harness, T2 built frontend artifact and T12-B final data-control endpoints plus earlier backend tests.
- **Produces:** README runbook and documented verification evidence for startup, ownership, local storage, provider data handling and deletion recovery.
- **Acceptance:** One documented Compose command starts a fresh checkout after configuration, without a model or host-published storage ports. Backend release evidence covers ownership, no implicit provider calls, retries/replay, purge and restart; inspect the export using a standard ZIP reader. The README explains local storage and deployment boundary, payloads/destination, no telemetry, export limits and provider retention. A live extraction-quality run is separate and authorized only.
- **Blocked by:** T2, T12-B
- **Plan mode:** skip
- **TDD suitable:** no — release verification and docs only; route defects to their owning task's test-first policy.
- **Verification:** Clean `docker compose up --build`, `./mvnw verify`, and a disposable database/volume restart and ZIP smoke check; use no real CVs, keys or postings.

#### Frontend

##### T12-F — Export and delete-all settings

- [x] **Do:** Add a minimal settings view for portable export and explicit local workspace deletion.
- **Consumes:** T12-B download, approval and purge-status contracts; T2 shell/catalog/client.
- **Produces:** Settings route, ZIP download, delete-all confirmation and pending/reset states.
- **Acceptance:** Export downloads a ZIP and makes no restore promise. Delete-all explains scope and limits before approval, including that local deletion cannot retract already-downloaded or provider-held data. Cancel does not purge. Pending survives reload, disables unavailable actions and reports progress. On completion the UI returns to the empty workspace without retaining stale Candidate content in client state.
- **Blocked by:** T2, T12-B
- **Plan mode:** medium — settle clearing cached browser data and recovering pending status after reload.
- **TDD suitable:** partial — test confirmation/download/purge states; manually verify copy and keyboard interaction.
- **Verification:** `npm test`; browser check live backend download, cancellation and resumed deletion on a disposable workspace.

##### T13-F — Browser release acceptance

- [x] **Do:** Run and document integrated browser acceptance and check the UI brief against the running workspace; do not add runtime behavior in this task.
- **Consumes:** T10-F extraction review, T11-F fit panel, T12-F settings, T2 first-run disclosure and test harness, T13-B release environment/runbook.
- **Produces:** Repeatable browser scenarios and recorded results for all five slice exits and the browser-facing spec §13 criteria.
- **Acceptance:** Run no-model manual tracking, fake-provider paste-to-tracked-Application, and full CV → Confirmed Evidence → assessment → Application flows against the running backend. Exercise stale views, duplicate replay, recovery and data controls. Check keyboard navigation, narrow-window readability, CJK and long messages. Verify the first-run disclosure and the per-action provider disclosures. No live provider calls in normal acceptance.
- **Blocked by:** T10-F, T11-F, T12-F, T13-B
- **Plan mode:** skip
- **TDD suitable:** no — acceptance orchestration only; route defects to their owning task's test-first policy.
- **Verification:** `npm run check`, `npm test`, `npm run test:e2e` and manual UI brief review; record the slice exit and spec §13 outcomes.

**Acceptance record, 2026-12-22 (at `84c29b6` plus the new specs).** All checks were run and all five slice exits pass. The findings below were resolved on 2026-12-23 (see Resolution), and T13-F was then ticked.

| Criterion | Result | Browser evidence |
|---|---|---|
| Slice 1 exit | Pass | `release-no-model.spec.ts`, `applications.spec.ts` (stale view, lost-response replay) |
| Slice 2 exit | Pass | `release-no-model.spec.ts`, `match.spec.ts`; the Hong Kong midnight fallback is covered by integration tests only |
| Slice 3 exit | Pass | `slice3-exit.fake-provider.spec.ts`, plus a manual drill: CV cleanup held, still pending after reload, resumed after restart, marker and pin kept |
| Slice 3A exit | Pass | All fake-provider specs also pass with `NEXTORA_E2E_PROVIDER=deepseek`; the cross-provider approval rejection is covered by backend tests |
| Slice 4 exit | Pass | `slice4-extraction.fake-provider.spec.ts`, `slice4-fit.fake-provider.spec.ts` |
| Slice 5 exit | Pass | `slice5-exit.fake-provider.spec.ts`, plus a manual drill: delete-all held, pending across reload and another route, resumed after restart. Fresh-checkout startup is T13-B evidence |
| Spec §13, 1 to 6 | Pass | The specs above. Exports are read with an independent ZIP reader |
| Spec §13, 7 and 8 | Not browser-facing | T13-B and backend ownership tests |

Findings, each for its owning task's test-first policy:

1. **T12-F, defect.** Opening or reloading `/settings` returns HTTP 404. The page still renders, because the not-found response carries the shell. `SpaFallbackController` does not list `/settings`, and neither `SpaShellTest` nor `app.spec.ts` covers it.
2. **T11-F, UI brief 2.1 Must.** The Jobs list does not show Evidence Fit as not run, current or stale. The API already returns `fitSummary`.
3. **T3-F, UI brief 2.1 Must.** The Jobs list does not show the poster when it differs from the hiring company.
4. **T3-F or T10-F, UI brief 2.2 Must.** Text excluded from model input is not marked in the original text. The API returns `sanitizations`; the frontend does not use it.
5. **T3-F, minor.** The Job page overflows sideways by 12 px at 320 px wide in English, and by 10 px at 390 px in the pseudo-locale. English at 360 and 390 px is clean.
6. **T6-F, minor.** The brief's fixed text "We won't guess." appears nowhere. Unknowns do explain their cause.
7. **T3-B, observation.** Instruction detection matches four fixed phrases, so "Ignore all previous instructions" is neither flagged nor excluded. The spec promises best effort only.

**Resolution, 2026-12-23.** Findings 1 to 7 are fixed test-first and verified:

- Finding 1: `/settings/**` served as the shell (`SpaShellTest`; `app.spec.ts` route check).
- Finding 2: the list shows Evidence fit. A Job with nothing to compare shows "Not ready" (`missing_inputs`, approved as an OpenAPI change; `EvidenceFitApiTest`, `JobsPage.test.tsx`).
- Finding 3: the list shows "Posted by" when the poster differs from the hiring company.
- Finding 4: text withheld from the model is marked and explained in the original-text pane; quotes do not overlap it (`OriginalText.test.tsx`).
- Finding 5: no sideways scroll at 320 px in English or pseudo-locale with long CJK text (`app.spec.ts`).
- Finding 6: Unknown Eligibility rows say "We won't guess." (`JobDetailPage.test.tsx`).
- Finding 7: "Ignore all previous instructions", "disregard the above instructions" and line-wrapped forms are excluded; ordinary wording is not (`JobTextPolicyTest`). The old English patterns were missing line breaks because `\s` in a Java string literal is a plain space.

**T10-F manual check (keyboard only, fake provider, 2026-12-23).** Tab to a quote control and Enter highlights the verified span and moves focus onto it; Escape clears the highlight. The check first found that focus stayed on the plain text after Escape, so the next Tab returned to the top of the page. Fixed test-first: Escape now returns focus to the field's quote control (`JobSourceReview.test.tsx`, `slice4-extraction.fake-provider.spec.ts`). No screen reader was used.

**Verification, 2026-12-23.** `npm run check` passed; Vitest 456 passed; no-model browser suite 67 passed, 1 skipped (phone-only layout test on desktop); fake-provider suite 14 passed with Anthropic and 14 with DeepSeek; backend `./mvnw verify` 344 tests, 0 failures, 1 skipped (symlinks on Windows), on host JDK 26, run before the frontend-only focus fix. No live provider call was made.

### Follow-up — Hong Kong wording and suggestions resolved in place

Added 2026-12-26 after a hands-on check with one English and one Chinese HK ad: 7 of 8 eligibility checks were Unknown, and five of those were stated in the ad and extracted with a verified quote. Two recognizer gaps the rules table does not yet cover (permanent identity card, year pairs) and two it describes too narrowly (several languages in one quote, alternatives) are added here.

##### T16-B — Recognize common HK wording

- [x] **Do:** Widen deterministic recognition without guessing.
- **Blocked by:** none (T6-B, T10-B done)
- **Acceptance:** Permanent residency offered as one option among alternatives stays Unknown. "full-time working experience" is a total cap. 香港永久居民 and an explicit requirement for the Hong Kong *Permanent* Identity Card are permanent residency; a plain HKID is not. "Graduated in 2024 or 2025" (consecutive years) is a date range; non-consecutive years and "or later" are not. A quote naming several languages with clear levels yields one condition per language; "or", spoken/written and generic "Chinese"/中文 clauses stay unresolved. Rules version `v4`.
- **TDD suitable:** yes
- **Verification:** `./mvnw verify`; existing near-miss fixtures pass unedited.

##### T16-F — Use a suggestion where it appears

- [x] **Do:** "Use this condition" beside Dismiss on extracted eligibility suggestions, and clearer wording.
- **Blocked by:** T16-B
- **Acceptance:** The action opens the matching add form with the quoted sentence; deciding fields start blank; one `PATCH` saves the row and dismisses the suggestion; a failed save keeps both. No model call.
- **TDD suitable:** partial — behavior test-first; layout checked by eye.
- **Verification:** `npm run check`, `npm test`, `npm run test:e2e:fake-provider`.

## Plan changelog

| Date | Change | Kind |
|---|---|---|
| 2026-11-23 | Created the type-1 plan; proposed stack pins, API, five delivery slices and T1–T13. | Initial |
| 2026-11-23 | At the user's request, grouped every slice into Backend and Frontend; replaced the ten mixed tasks with focused `-B`/`-F` handoffs. Updated API ownership, dependencies and verification; kept product behavior and all five integrated exits. | Material — task dependencies and verification |
| 2026-11-30 | T5-B implemented from its type-2 plan: pinned the four statement IDs and truth table (pure overlay; `non_resident_needs_sponsorship` never clears an existing Work Permission), the language scale `none/basic/conversational/proficient/fluent` (native folds to fluent in T6-B), and mirrored Job-module vocabularies for degree level, desired level, work mode and employment type. Added `/profile`, `/profile/work-rights-statement` and migration `V4__candidate_profile.sql`. | Equivalent — implementation discovery |
| 2026-11-30 | T5-F implemented (not yet ticked: browser and visual review pending). Unanswered and Not sure share one stored null, so both show as unanswered; the work-now follow-up appears only after statement c; "something else" sends nothing and shows the three separate questions; languages are three fixed rows plus an add-another row; the prototype's "missing answers" card and variant switcher are not built (T6-F and prototype-only). | Equivalent — implementation discovery |
| 2026-11-30 | T5-F stage 2 (not yet ticked): residency gets a Clear answer control, and the statement-c follow-up offers all four work-permission options so a stored unrestricted permission stays visible. Profile saves run one at a time and compute each list from the newest saved Profile, and an in-flight background refresh cannot overwrite a save. Languages render from the saved Profile, so a rejected entry is not kept. | Equivalent — implementation discovery |
| 2026-11-30 | T5-F stage 3 (not yet ticked: notes-disclosure arrow, chip wrapping and the 1280 px comparison are still open): failed saves show messages on their own question, row or situation list; experience outside 0–60 years or 0–11 months is not sent; a saved situation shows a summary with Change, and a saved a or b returns to it; the Unknown explanation shows under unanswered work-rights questions; degree months show as month names. | Equivalent — implementation discovery |
| 2026-12-07 | T6-F implemented and ticked. Job list shows conflict/unknown counts; Job page shows advisory Eligibility and separate Preferences, with in-place answers for work rights, language, experience and a link for graduation dates. Results refresh after Profile/Job edits and at Hong Kong midnight. The browser spec (`frontend/e2e/match.spec.ts`) passes on the Compose stack (47 other browser tests pass too, one skipped existing test). The Evidence Fit mount point is a placeholder for T11-F. Playwright runs one worker so Profile-changing specs do not race. | Equivalent — implementation discovery |
| 2026-12-12 | T7-B implemented and ticked. V6 adds owner-qualified CV parent and submitted-version references. The existing private volume stores originals unchanged; a bounded local Tika worker parses PDF/DOC/DOCX with no OCR or provider. `cv_delete` commits a redacted pending state before cleanup. The worker resumes from PostgreSQL and leaves a minimal marker without clearing Application pins. The OpenAPI contract, generated client, 139 backend tests, and disposable Compose upload/download and interrupted-deletion restart smoke pass. T7-F UI, T9-B Evidence integration and the Slice 3 exit remain open. | Equivalent — implementation discovery |
| 2026-12-13 | T7-F implemented and ticked. The CVs page uploads, renames, sets or clears the default, archives, opens originals and permanently deletes after a `cv_delete` confirmation and a typed name; retries reuse the action id and token. Low/no-text rows point to manual Evidence; pending and deleted rows are minimal markers. The Application sheet has a submitted-CV picker that never pins the default; the Applications list and Job attempts show the pinned name, Deleting… or Deleted CV. The CV list polls every 3 s only while a deletion is pending (paused in a hidden tab, refreshed on return) and refreshes Applications when it completes. Each available row has a `cv-suggestions` mount for T9-F. Browser-checked on a disposable Compose stack with held and released deletion. | Equivalent — implementation discovery |
| 2026-12-13 | T8 implemented and ticked. V7 stores owner-scoped action reservations and metadata-only call logs. Explicit `extract_job`, `suggest_evidence` and `map_requirements` confirmations bind the configured Anthropic model and exact data categories. The gateway admits each attempt outside the owner lock, retries at most twice inside a 120-second budget, and discards replies after deletion, reset or a changed snapshot. `com.anthropic:anthropic-java:3.5.0` is exercised only against a loopback fixture; its API key is sent as a bearer credential. No live provider call is made. T9-B still owns suggestion persistence. | Equivalent — implementation discovery |
| 2026-12-13 | T9-B implemented and ticked. V8 adds owner-qualified `evidence_item` and `workspace_state.confirmed_evidence_revision`. Manual create is confirmed; `PATCH` edits confirmed claims; `review` confirms (optionally with edits), rejects suggestions, and withdraws confirmed claims; withdraw-to-rejected covers both, so no fourth status is introduced. Confirmed Evidence revision advances only when the `FitSource.Claim` projection changes. `confirmedSnapshot` returns FitSource claims for T11-B. CV deletion acceptance marks derived rows source-closed in the same transaction, hiding unconfirmed rows immediately and deleting them during cleanup; confirmed rows survive and a later withdrawal removes a source-closed row rather than leaving hidden data. The suggestion endpoint sends admitted extracted text only through the gateway's guarded publication. 204 backend tests pass; the SPA exits remain for T9-F. | Equivalent — implementation discovery |
| 2026-12-14 | T9-F implemented and ticked. Evidence has To review / Confirmed / Rejected tabs grouped by kind, an empty-library start state, manual entry (confirmed, no model or grant), confirm, edit-and-confirm (changed fields only), reject, edit of confirmed claims, and a withdraw that asks first because rejected is final. Review keeps place by focusing the next card on screen. `/evidence/<id>` opens one Item for T11-F citations; a missing or foreign ID shows not-found. Provenance names a CV only while it is available, else "From a deleted CV". Each CV row offers the suggestion action behind a disclosure naming provider, model and extracted CV text; one grant per attempt, a retry reuses the action id, and each disposition and problem has its own message; low-text, pending and deleted CVs offer none, and with no model it is disabled with a reason. Verified with Vitest, `npm run check` and 57 Playwright runs against a disposable no-model Compose stack, plus a manual browser pass (validation, revision behaviour, CV deletion hiding unreviewed rows and keeping Confirmed Evidence, 390 px). No runnable test provider exists, so the browser suggestion flow mocked only the model status, grant and suggestion calls; the Slice 3 exit's "with the test provider" step stays open. The formatjs lint guard test can time out under full-suite load (pre-existing). | Equivalent — implementation discovery |
| 2026-12-15 | Slice 3 review fixes and exit. A blank CV label is stored as no label and names the CV by its file, so typed deletion cannot be skipped. A recorded failed or interrupted suggestion is terminal: a new Send issues a fresh action and grant. The grant echoes the provider and disclosure version the workspace reports; the intent contract is widened and the backend still accepts only its configured values. The submitted-CV picker marks the default CV without selecting it. Explicit review decisions are required and a missing Evidence kind returns a coded 400. A timed-out CV read no longer blocks pending cleanup. The Slice 3 browser exit passes against the real backend and database with only the model provider faked (`npm run test:e2e:fake-provider`, both projects): upload, explicit suggestion, edit-and-confirm, submitted-CV pin, typed deletion, and cleanup to Deleted with the pin and confirmed evidence kept. The fake provider runs only from backend test classes and is never packaged; the test launcher serves the built frontend from the classpath, so no asset-location setting was added to production. The interrupt-and-restart part of the exit remains covered by the earlier Compose smoke and `CvLifecycleTest`. The Evidence form refactor (S7) is deferred; the Eclipse ignore commit (P6) is accepted as-is. | Equivalent — implementation discovery |
| 2026-12-15 | Slice 3 orange review follow-ups. CV parsing gives the worker a private byte-identical copy capped at the upload limit, force-stops within a one-second grace, quarantines an unconfirmed worker and rejects another parse until the existing cleanup tick reaps its scratch; transient unlink failures are retained for retry without replacing the primary failure. Evidence now owns the CV lifecycle hook contracts and suggestion result; CV returns Evidence's result without importing llm, and ModelStatus lives in llm. Equivalent moves: `cv/CvDerivedEvidenceCleanup.java` and `cv/CvEvidenceSourceClose.java` to `evidence/`, and `workspace/ModelStatus.java` to `llm/`; public API, schema and transaction placement are unchanged. Failed extraction points to manual Evidence with failure-specific copy; Evidence provenance separates loading, unavailable, pending and deleted sources and resolves names through the CV view model; accepted deletion replaces the matching cached CV with its pending marker before refreshing, so a failed refresh still polls to completion. The fake provider counts every entry through a test-launcher-only read-only endpoint and forces its fake configuration above inherited environment variables; the backend integration test and both browser projects check the count is unchanged through upload and disclosure and increases exactly once after Send. Verification: backend clean verify (218 tests), `jdeps` shows no production evidence → cv, cv → llm or llm → workspace references and the packaged jar contains no test launcher; frontend check and 368 Vitest tests; fake-provider browser exit 2 passed; no-model Compose browser suite 57 passed and 1 skipped, plus browser and API checks for failed-extraction guidance and pending deletion surviving app restart with content denied (409), pin and Confirmed Evidence kept, then cleanup to Deleted. | Equivalent — implementation discovery |
| 2026-12-15 | Added Slice 3A with T14-B (single-sourced provider identity and startup selection), T15-B (DeepSeek task provider) and T14-F (active provider shown in the UI). Claude stays the default; DeepSeek is selectable for low-cost development runs. Spec section 7.7 was amended the same day. Adds one shared contract (`NEXTORA_LLM_PROVIDER` and the active-provider source of truth) and a provider-selection row to the blast-radius table. Slice 4 fake-provider work is not blocked, but prompt tuning in Slice 4 should follow Slice 3A. Needs approval before work begins. | Material — new tasks and shared contract |
| 2026-12-18 | T10-B implemented and ticked. `POST /jobs/{id}/extraction` uses the existing gateway with `extract_job` confirmation, stores only sanitized text outbound, verifies exact original UTF-16 spans, and publishes atomically under an action marker so late replies cannot overwrite newer work or resurrect deleted Jobs. V9 adds review metadata, legacy-ambiguous keys and the action marker. Candidate scalars and whole edited/cleared lists stay protected; unverified, invalid or legacy-ambiguous suggestions remain review-only. Allowlisted projections reuse the supported condition families; unresolved conditions remain review-only `unknown` rows in detail and list assessments. Frontend types regenerated from OpenAPI 3.0.3; fictional fixtures added under `fixtures/extraction/`. Verification: backend `./mvnw verify` with clean provider environment passed 292 tests; frontend `npm run check` and 376 Vitest tests passed. | Equivalent — implementation discovery |
| 2026-12-20 | T11-B implemented and ticked. V10 adds owner-scoped `evidence_fit_attempt` rows keyed by the `(jobRequirementsRevision, confirmedEvidenceRevision)` pair and per-Job refresh sequence, with composite Job cascade and call references. `POST /jobs/{id}/match/evidence-fit` reuses the existing `map_requirements` disclosure, gateway retries/replay and metadata logs; it admits sorted minimal Requirements and Confirmed Evidence claims only, validates citations and notes row by row, and publishes atomically only while the pair and latest admitted sequence still match. Stale inputs hide all mapping rows; same-revision failures/interruptions expose `unable_to_assess` and retain the last usable result separately as dated `previous`; in-flight view moves previous rows aside. Fresh changed/superseded discards return 409 `FIT_INPUTS_CHANGED`/`FIT_SUPERSEDED`, with replay distinguished from the stored attempt metadata. `GET /jobs` adds batched state-only `fitSummary`; `MatchView` adds `fit`. `GET /evidence` presence/revision is read without loading claims; gateway exposes batched action metadata. OpenAPI and generated client updated. Verification: backend `./mvnw verify` with clean provider environment passed 314 tests; frontend `npm run check` passed; Vitest passed 399 tests on rerun (one pre-existing formatjs lint-guard timeout occurred once under full-suite load and passed 6/6 alone). T11-F remains. | Equivalent — implementation discovery |
| 2026-12-20 | T11-F implemented and ticked. Job detail shows requirement-level Evidence fit grouped by priority, with cited Evidence links, distinct none/unable/not-run/stale/refreshing/previous states and an explicit disclosed refresh; the fit panel never starts a check on its own. Delivery stage 2 fixed the browser-check findings: previous rows grouped by priority, focus restored to the trigger after Cancel or Escape, and a state-specific refresh control (primary when stale, plain retry when unable, small and right-aligned when current). Verification: frontend `npm run check` and `npm test` (430 tests); the fake-provider browser check covered not-run, current, unable with previous result, stale, the dialog and focus, provider calls only on Send, and a 390 px layout. The right-alignment rule was confirmed in the built bundle and in the page, not after a server restart. | Equivalent — implementation discovery |
| 2026-12-22 | T12-B implemented and ticked. V11 adds `workspace_state.purge_pending`; `GET/POST /workspace/delete-all` expose generation-bound `workspace_delete_all` approval (issued through the existing `ConfirmationStore`/`ConfirmationVerifier` seam, not a new `ActionConfirmation` class), invalidate old grants and publish a durable pending gate checked by owner transactions and a pre-body request-generation filter. `GET /workspace/export` streams a versioned ZIP v1 from one immutable snapshot with visible Evidence Fit results only, safe call metadata, active/archived CV bytes and extracted text, minimal pending/deleted markers, and no hidden mappings. Delivery uses a bounded nonblocking queue, one export slot per owner, a 60-second default deadline and Spring-managed async lifecycle; accepted CV deletion or purge cancels included exports and faults abort without a complete archive. Purge records owner/epoch upload leases, scopes parser runs by owner/epoch with child lock and revocation markers, sweeps files and runs without following links, then deletes owner rows atomically and resumes through a single-flight restart worker; late provider success/failure during pending is a terminal discard without a write. Verification: backend `./mvnw verify` with clean provider environment passed 341 tests (1 skipped: symlink creation unavailable on this Windows host); frontend `npm run check` passed; the full Vitest run passed 430 tests on rerun (the first run hit the pre-existing formatjs guard timeout, and that file passed 6/6 in isolation). New tests cover recovery, rollback, ownership, archive redaction, cancellation, stalled-client capacity and read faults. T12-F remains. | Equivalent — implementation discovery |
| 2026-12-22 | T12-F implemented and ticked. `/settings`, linked from the sidebar footer, downloads ZIP v1 (stated as not restorable) and offers delete-all behind a scope-and-limits dialog with a typed word; the grant binds the generation read at confirm time and a failed request is never resubmitted. A gate around the shell shows a status screen while deletion is pending, polls, and reloads the page once it finishes (also for other tabs, by a 10-second idle poll or refocus). No prototype screen exists for Settings, so it uses existing primitives. Verification: frontend `npm run check`, build and 447 Vitest tests passed; on a disposable Compose stack, export, cancel, approval, pending across reload, resumed deletion and tab reset passed, and keyboard focus and layout were checked at 390 px and 1280 px (focus return after the dialog and during export fixed test-first). Screen-reader behavior was not checked. T13 remains. | Equivalent — implementation discovery |
| 2026-12-22 | T13-B implemented and ticked. README documents Compose startup and local settings, the loopback/single-user boundary, local PostgreSQL and volume storage with temporary parser scratch, no telemetry, active provider destination and minimized payloads, the three-attempt budget, metadata-only call logs, provider retention, ZIP v1 contents/redaction with no restore promise, CV-deletion markers, delete-all pending gate and recovery, and backend verification commands. Verified on a fresh clone at `a6872be` in isolated project `nextora-t13b-v1` with a disposable `.env` and no provider keys: backend `./mvnw verify` passed 341 tests (0 failures, 0 errors, 1 skipped: `CvFileStoreTest.ownerSweepNeverFollowsALinkOutOfItsNamespace`, because symlink creation is unavailable on Windows) under host JDK 26.0.1 and Maven 3.9.9 (wrapper LF-normalized in the disposable clone; Java 25 target confirmed by class major version 69); `docker compose config --quiet` and `docker compose up --build -d` published only `127.0.0.1:8080`, kept PostgreSQL private and healthy, mounted the two named volumes plus a 64m/0700 tmpfs scratch, applied 11 migrations and reported local/no-model status; the same-origin shell, built assets and OpenAPI returned 200. A public API smoke created a fictional mixed-language Job, corrected manual fields and requirements, added manual Confirmed Evidence, uploaded `synthetic.pdf` (active/ready) and pinned it on an Application; `llm_call_log` stayed at 0, `docker compose restart` preserved all records and bytes, and a Python 3.12 `-I` `zipfile`/`json` read verified a CRC-clean ZIP v1 (manifest `formatVersion` 1, eight JSON resources plus a CV entry byte-identical to the fixture, empty `model-calls.json`, no secrets or internal paths). The recovery drill used a temporary app-only overlay with `JAVA_TOOL_OPTIONS=-Dnextora.workspace.purge-scheduler=false`: generation-bound approval returned 202 pending at generation 2 with `epoch=2, purge_pending=t`, owned reads/export returned 409 `WORKSPACE_DELETION_PENDING`, and status/workspace stayed readable; recreating with `compose.yaml` alone ran purge to ready at generation 2, left 0 CV and scratch files and cleared rows (`applications=0`, `cv_version=0`, `evidence_item=0`, `llm_call_log=0`), an empty export had 9 entries and no `cvs/`, and creating a new Job succeeded. Only the labeled isolated containers and volumes were removed; pre-existing stacks were untouched. No live provider call, browser acceptance or live extraction-quality run was performed; T13-F remains. | Equivalent — release verification and runbook |
| 2026-12-22 | T13-F acceptance run and recorded under the task; not ticked, because the UI brief review found open defects. Added repeatable specs (`release-no-model`, `slice4-fit.fake-provider`, `slice5-exit.fake-provider`, shared `e2e/support`) and extended the test-only `FakeProviderApplication` with a fit hold and a DeepSeek fit reply; no runtime code changed. Results: `npm run check` passed; Vitest 447 passed; no-model browser suite 65 passed, 1 skipped (phone-only layout test on desktop); fake-provider suite 14 passed with Anthropic and 14 with DeepSeek; backend `./mvnw verify` 341 tests, 0 failures, 1 skipped (symlinks on Windows), on host JDK 26. Both sizes (1280x800, 390x844), keyboard focus, CJK, long text and pseudo-locale were reviewed on a disposable Compose stack, since removed. The flows checked for external requests made none, and no live provider was called. Not checked: screen-reader behavior, browsers other than Chromium, and live extraction quality. T10-F is implemented (`0cf2103`, `ad26e44`) and its browser flow passes here, but it stays unticked because its manual source-review and accessibility check is not recorded. The README's export section was corrected: suggested and rejected Evidence Items are exported. | Equivalent — release verification |
| 2026-12-23 | Resolved T13-F findings 1 to 7 test-first (see the resolution note above). The list fit state gained `missing_inputs` (an approved OpenAPI contract change) so Jobs with nothing to compare show Not ready, not Unable to assess. The T10-F keyboard check found focus lost after Escape; it was fixed test-first. T10-F and T13-F are ticked. Not checked: screen readers, browsers other than Chromium, live extraction quality. | Equivalent — implementation discovery |
| 2026-12-23 | T11-B/T11-F: prohibit fit scores, bands and suitability percentages; allow a factual percentage only in a verified quotation from the row’s cited Confirmed Evidence. | Material clarification — user agreed; no API change. |

Record equivalent implementation discoveries (including moved files) here and continue. For task splits/merges, partition acceptance, assign replacement IDs, and rewire downstream dependencies before work begins. If behavior, shared contracts, dependencies, verification policy or risk changes materially, update this plan and get agreement before continuing.
| 2026-12-26 | Added T16-B and T16-F after a hands-on HK-ad check: recognizer covers the Permanent Identity Card, consecutive graduation years, several languages per quote and alternatives; suggestions can be turned into conditions in place. Spec §7.5 gained one sentence on the Permanent Identity Card. | Material — recognized conditions; user approved |
| 2026-12-26 | T16-B and T16-F implemented and ticked. Each editor renders its own suggestion form under the suggestion, reusing its fields and save payload, instead of prefilling the shared add row. Using a suggestion adds one entry and dismisses the whole suggestion. `./mvnw verify` 401 tests, 0 failed, 1 skipped; Vitest 515 passed; fake-provider browser suite 16 passed. Under load, the in-place work-permission test and the formatjs lint test sometimes fail, also without this change. No live provider call; the no-model browser suite was not run. | Equivalent — implementation discovery |
