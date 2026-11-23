# Implementation plan: Workspace core

- **Spec:** [Workspace Core: Design Spec](../specs/2026-11-11-workspace-core-design.md)
- **Created:** 2026-11-23
- **Status:** Proposed for approval. This is the type-1 task map, not authorization to implement.
- **Goal:** A Candidate can save a Job, understand its conditions and supporting evidence, and track a real Application attempt locally. Deliver the manual path first; model assistance is optional and never required to track an Application.

## Discovery and scope

- **Reuse:** [CONTEXT.md](../../../CONTEXT.md) for domain terms, [ADRs 0001–0007](../../adr/) for boundaries, and the [UI brief](../../design/ui-brief.md) and [prototype notes](../../design/prototype-notes.md) for presentation and known gaps. The tracked tree contains documentation only; there are no runtime modules, tests, or toolchain files to extend. The spec still says “Draft for review”; this plan treats the user's system-design completion as the handoff to planning. It does not change the spec's status or content.
- **Constraints:** One Spring Boot application, one PostgreSQL database, local file storage, one same-origin browser app, no telemetry. Every domain operation is reachable through the public backend API. Every user-owned record is scoped to `CurrentUser`; UI state and opaque IDs are not ownership checks. The spec governs behavior when the prototype differs.
- **Anti-goals:** No reuse of prototype or reference-product code/assets, no fetching source links, no OCR, no scores or bands, no generated application materials, no hosted auth, no agent, and no import or restore. English ships; Chinese inputs work without script conversion. Prototype sample controls are not production features.

## Planning decisions

| Spec open item | Decision for this plan |
|---|---|
| Java and Spring Boot | Eclipse Temurin Java **25 LTS**, Spring Boot **4.1.3**, Maven Wrapper, Spring MVC and explicit Spring JDBC queries/transactions. Use PostgreSQL **18** in Compose and Testcontainers, and Flyway for incremental schema changes. [Java LTS roadmap](https://adoptium.net/support/), [Boot requirements](https://docs.spring.io/spring-boot/4.1/system-requirements.html), [4.1.3 release](https://github.com/spring-projects/spring-boot/releases/tag/v4.1.3). |
| Web and API tooling | React + TypeScript (Vite, npm lockfile), Tailwind and shadcn/ui. OpenAPI 3.0.3 contract checked in and served from the backend; generate TypeScript paths with [`openapi-typescript`](https://openapi-ts.dev/) and use `openapi-fetch` for transport. Validate actual HTTP requests/responses against the contract; generated types alone do not prove conformance. JUnit and Testcontainers for server tests, Vitest/Testing Library for component behavior, Playwright for real browser-to-backend checks. Pin remaining tool versions at bootstrap. |
| Provider SDK | Use the official [`com.anthropic:anthropic-java:3.5.0`](https://github.com/anthropics/anthropic-sdk-java/releases/tag/v3.5.0) inside the Claude adapter only. Its Messages API supports structured responses and explicit client timeouts/retries. Use `ANTHROPIC_API_KEY` and a configurable model (`ANTHROPIC_MODEL`, default `claude-opus-5-5`); no implicit credentials. T8 verifies the pinned dependency and wire behavior locally before the adapter is used. No live calls for this plan. |
| CV storage and deletion marker | Local directory in a Compose volume, opaque per-owner file keys behind `CvFileStore`, no direct serving from that directory. PostgreSQL stores extracted text, metadata and lifecycle state. Use [Apache Tika 3.3.3](https://tika.apache.org/) with only the required PDF/Word parsers; verify PDF, DOC and DOCX on fixtures in T7. Deleted marker retains ID, owner, lifecycle state and deletion timestamp for history; no filename, label, text, file key, or parent metadata on the marker. |
| Eligibility rule table | A versioned, allowlisted recognizer over explicit English and Chinese conditions; unrecognized or ambiguous wording remains `unknown`. The first supported families and representative fixtures are below. Keep recognition distinct from comparison; an extracted `mandatory` flag is not evidence of a mandatory condition. |
| Extraction quality set | Check in author-written, privacy-safe representative HK ads: at least one English, one Traditional Chinese and one mixed ad, plus ambiguity and poor-structure cases. Use fictional companies and expected fields/quotes. Add real ads only with permission to keep and send them. The live evaluation is opt-in and outside normal verification. |
| Export and delete-all | Versioned ZIP: UTF-8 `manifest.json`, machine-readable JSON by resource, and unchanged available CV files under opaque IDs with a manifest mapping. Include retained markers and call metadata, not secrets, internal paths or provider payloads. No import/restore promise. Delete-all clears the Candidate's app-managed records/files, including retained markers, pending cleanup and call logs, but cannot retract downloaded exports or already-sent provider data. |
| Language and preferences | Use explicit comparable values only. Compare language levels on one recognized ordered scale per language; spoken and written qualifiers not represented by the profile stay `unknown`. Compare district/work mode/employment type/desired level by normalized codes; compare a salary floor only with an explicit comparable HKD pay period (use monthly HKD in v1; a range straddling the floor is `unknown`). Target roles are stored preferences, not an eligibility rule. See the fit and preference boundaries below. |
| Translation | Use [`react-intl` / FormatJS](https://formatjs.github.io/docs/react-intl/) and ICU JSON messages with named arguments and plurals. Scan visible text and accessibility attributes for uncataloged literals; extract ID usage, validate ICU syntax, and compare keys with every non-test catalog. Use `Intl` for locale-aware dates/numbers with an English fallback and HK timezone for assessment/deadline dates. Pseudo-locale is test-only. Chinese catalog content/review stays deferred (spec §14.9). |

**Planning choices to review at approval.** The spec asks for an employment-type preference comparison (§7.5) but does not list a matching profile field (§6); add an optional `preferredEmploymentTypes` list, never infer it. Record the salary floor as monthly HKD and never infer periods for a Job. Expose confirmed Job removal only for Jobs without Applications (`JOB_HAS_APPLICATIONS` otherwise), so removing an original cannot silently erase tracking history. Export and delete-all get a minimal settings surface: they are in product scope (§11), although excluded from the prototype brief. Direct moves to `applied` remain allowed but require backend-verified confirmation (§15.1); the tracker never submits an external application.

### Initial deterministic rules and fixture boundaries

| Family | Supported comparison | Must remain unknown / never become a failure by inference |
|---|---|---|
| HK work rights | Explicit permanent-residency requirement (e.g. “Hong Kong permanent residents only” / “只限香港永久性居民”); explicit current permission; explicit employer sponsorship **to start**. Evaluate each against its own self-reported fact. For a combined no-sponsorship-now-or-future condition, assess a definite start contradiction if known, but never infer a future fact or report a full pass from start alone. | HKID alone, visa labels or notes, restricted permission when its effect cannot be established, and unspecified or solely future sponsorship. |
| Languages | Recognized language and level, including Cantonese, English and Mandarin; compare only matching scope and a shared ordered level (e.g. basic, conversational, proficient, fluent). Define deliberate EN/ZH phrase-to-level mappings and test their equality boundaries. | Omitted languages, incomparable notions of proficiency, and requirements with unsupported modality or qualifiers. |
| Graduation | Explicit cohorts, date ranges and recognizable relative windows (e.g. “graduated within the past two years” / “須於過去兩年內畢業”). Select most recent completed degree in scope; consider expected dates only if explicitly allowed. Honor an explicit reference date or resolvable event; otherwise only an unstated reference falls back to HK assessment date. For month precision, assess the entire possible date interval. | Invitations or vague recency, a named event with no date, only expected graduation when completion is required, and a month that straddles a cutoff. An expected date never becomes completed when time passes. |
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
| Provider: `llm/LlmGateway.java`, `TaskProvider.java`, `ClaudeTaskProvider.java`, `LlmCallLog.java`, `backend/src/main/resources/llm/` | Create | Admit typed tasks, run bounded attempts, adapt the SDK, log metadata, store prompts/schemas | task methods `extractJob`, `suggestEvidence`, `mapRequirements`; `availability()` |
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
| Shared API and catalog | API/frontend drift or hard-coded copy | Publish the same schema used for client generation; verify problem/enum/state payloads with real controllers. Enforce catalog use by static checks plus component tests of actual errors and text. |

## Public API handoff

All paths below are under `/api/v1`. JSON unless noted; UUIDs are opaque. Server-derived facts, origins, states and revisions are read-only. Normal validation returns `400` with field/code details; unavailable resources/references use `404 NOT_FOUND`; stale state, conflicting reuse and lost eligibility to act use coded `409` responses; files may return `413`/`415`; provider disabled/unavailable uses a typed `503` where the operation does not return a domain-level outcome. Errors use `application/problem+json` (`type`, `status`, `code`, optional structured fields); any required problem title is protocol metadata, never localized UI copy. Exact DTO property optionality, enum spellings and response examples are finalized in the owning type-2 task before implementation.

| Owner | Operations | Request/result contract |
|---|---|---|
| T1/T8 | `GET /openapi.yaml`, `GET /workspace` | OpenAPI artifact; workspace returns local storage indicator, `model: {available, provider, model?}` and disclosure version. No secret fields. |
| T4/T7/T8/T12 | `POST /confirmations` | Local interactive confirmation for `{purpose, resourceId?, actionId, expectedRevision?, intent}` → short-lived opaque `confirmationToken`. Verify it against the current Candidate and exact action/resource/expected revision, including approved fields or disclosure data categories. Use a same-origin, CSRF-protected browser interaction session for issuance; do not issue tokens inside action services or expose a general approval-minting credential to future agents. This is an explicit local approval boundary, not authentication or proof of a human against an untrusted local process. Future agent access needs an authenticated approval issuer outside agent authority. |
| T3 | `GET /jobs`, `POST /jobs`, `GET /jobs/{id}`, `PATCH /jobs/{id}`, `DELETE /jobs/{id}`, `POST /jobs/duplicate-check` | Create from `{rawText?, sourceUrl?, fields?}`; preserve raw text. Return possible duplicates as warnings scoped to the Candidate; no automatic merge or fetch. Patch structured fields/conditions only. Confirmed removal refuses if there are Applications and removes dependent match data otherwise (T11 adds its cleanup). |
| T4/T7 | `GET /applications`, `POST /applications`, `GET /applications/{id}`, `PATCH /applications/{id}` | List with `status` filter and deadline sort; `create({jobId, deadline?, notes?, submittedCvVersionId?})` → initially `saved`. Patch attempt-specific attributes and allow explicit pin correction when recording what was actually submitted. Status and its revision cannot be patched here. `JobSummary` remains live. CV reference support lands in T7. |
| T4 | `POST /applications/{id}/status-actions`, `GET /applications/{id}/events` | `{actionId, expectedStatusRevision, toStatus, note?, confirmationToken?}` → `{actionId, eventId, replayed, currentStatus, statusRevision}`. Bind `applied` approval to the intent. `STATUS_STALE` carries current status/revision with no write; distinct reuse of an action ID is `ACTION_ID_CONFLICT`. Same-status no-op appends no event; creation is not a transition from an invented prior status. |
| T5 | `GET /profile`, `PATCH /profile`, `POST /profile/work-rights-statement` | Model-free facts/preferences. Omitted patch fields are unchanged; explicit null/“Not sure” clears a fact. Structured dates carry precision and completed/expected separately. `{statementId}` applies only the published whole-message fact mapping. |
| T6/T11 | `GET /jobs/{id}/match`, `POST /jobs/{id}/match/evidence-fit` | `MatchView`: `eligibility[]`, `preferences[]`, `fit` (`not_run`, `current`, `stale`, `unable_to_assess`), version/basis data and per-requirement mappings. GET computes deterministic results locally. POST `{actionId, confirmationToken}` only; obsolete response returns `FIT_INPUTS_CHANGED` (or superseded if a newer request won), never the obsolete mappings as current. Job list adds derived summaries, not a fit score. |
| T7 | `GET /cv-versions`, `POST /cv-versions`, `GET /cv-versions/{id}`, `PATCH /cv-versions/{id}`, `GET /cv-versions/{id}/content`, `PUT /cv-versions/default`, `DELETE /cv-versions/{id}` | Multipart `{file, label?, parentVersionId?}` → `CvVersion` including extraction and lifecycle codes. PATCH label/archive state, PUT `{cvVersionId: id|null}`, GET binary only when available. Confirmed DELETE takes the action ID and token in headers (also used for Job removal), not a DELETE body, and returns `202` pending. Default suggests an active version; it never pins a CV automatically. Archived content is retained, and an archived version can be explicitly recorded as the CV actually submitted; pending/deleted versions cannot be newly pinned. Poll resource/list for lifecycle completion. |
| T9 | `GET /evidence`, `GET /evidence/{id}`, `POST /evidence`, `PATCH /evidence/{id}`, `POST /evidence/{id}/review`, `POST /cv-versions/{id}/evidence-suggestions` | Manual create is explicit evidence approval; suggestions begin `suggested`. `review({decision, edits?})` supports confirm/edit-and-confirm, reject, and explicit withdrawal from Confirmed Evidence. Provider action requires `{actionId, confirmationToken}` and only publishes if CV and owner state are still valid. |
| T10 | `POST /jobs/{id}/extraction` | `{actionId, confirmationToken}` → updated job view with review state, field origins, quotes and verifiable spans. Never accepts model input directly from the client or overwrites Candidate edits. Failure leaves the saved Job available (`needs_review`). |
| T12 | `GET /workspace/export`, `POST /workspace/delete-all`, `GET /workspace/delete-all` | Local ZIP attachment; delete-all takes `{actionId, confirmationToken}` → `202` pending, status recoverable after restart. Pending gate refuses new writes and content reads. When complete, `/workspace` again exposes the empty local workspace; no user data or export staging survives in active app storage. |

### Shared execution contracts

- **Ownership and concurrency.** Use short owner-guarded DB transactions for mutable snapshots, revisions and publication, with a per-Candidate coordination row in this single-process deployment. Gate CV reads and file streaming against deletion/purge separately and bound their lifetime. Retry, file cleanup and network calls do not keep a database transaction open. Record a workspace generation/epoch so responses from before delete-all cannot recreate data or log rows in a reset workspace. Database constraints backstop service checks; respond without disclosing ownership. Test failure, rollback and interleavings against PostgreSQL, not repository mocks alone.
- **Immutable sources and correction.** `rawText` is immutable after save; text-derived copies serve duplicate detection and outbound sanitization only. Store origin/review state per Job field. Extraction merges under the current Job guard without overwriting manual/user-edited fields, including edits during the call. Evidence Item confirmation is independent of CV content; pending and deleted CV references never expose hidden bytes or extracted text.
- **Provider action.** Admission binds Candidate, purpose, target, action ID and disclosure to a local explicit request. `extractJob` takes sanitized Job text only; `suggestEvidence` takes extracted CV text only; `mapRequirements` takes requirement IDs/text and confirmed Evidence Item IDs and needed attributes only. No Profile, unrelated records, URLs to fetch, or files. Default is initial attempt plus at most two retries within the action budget; recheck lifecycle before new dispatch/retry. Reserve the action ID per Candidate and purpose before outbound work; replay of that action returns its recorded disposition or an in-progress code without a second outbound action. On restart, abandon interrupted reservations without resending; a deliberate retry after a terminal or interrupted result uses a fresh action ID and confirmation. Persist call metadata per attempt (including discarded replies unless the workspace epoch was purged). Treat refusal/truncation/schema failures as non-usable results. No raw provider request/response logging. Any provider-side fallback must stay within the disclosed provider, configured budget and logged outcome; no alternate provider without new disclosure.
- **Freshness.** Compare the actual provider-facing Job Requirements and Confirmed Evidence snapshots: change any sent attribute or membership and its relevant revision advances; unrelated note/preferences edits do not stale Evidence Fit. Preserve enough published metadata to label a previous result stale without presenting it as current support. Eligibility and Preference Match are live projections; GET evaluates with injected `Clock` (Hong Kong date) and must not return a prior-day fallback as current. Profile or Job updates invalidate/refetch affected UI views; crossing HK midnight also refreshes a visible fallback assessment without a provider action.
- **Lifecycle.** CV cleanup first ensures no new read, selection, export or provider admission, then removes original and extracted text and drops unconfirmed CV-derived items. Missing file is an idempotent success; an I/O error leaves pending. Keep pinned references and independently confirmed items, and detach parent links from the deleted marker. Before a reply inserts suggestions, test CV availability and publish in the same guarded transaction; an already-admitted call may finish, but its late reply cannot write. Apply the same barrier to account-wide data deletion, which also removes markers and partial uploads according to the storage ownership layout.

## Delivery and subtasks

Approval of this plan comes first. For `Plan mode: high`, use **planning-subtasks** in Plan mode and get the type-2 plan approved. For `medium`, investigate only the named uncertainty and write a type-2 plan if it still needs resolution. `skip` means this handoff is ready. For `TDD suitable: yes` and the testable part of `partial`, use strict RED/GREEN per behavior; a failing scoped test precedes production for that behavior. Commands below are planned entrypoints, not claimed existing: backend commands run from `backend`, frontend commands from `frontend`; `./mvnw` has a `mvnw.cmd` equivalent. End each slice by demonstrating its integrated exit beyond the individual task checks.

### Slice 1 — Save a Job and track an Application without a model

**Exit:** From a clean Compose workspace with no key, the browser saves a pasted Job, offers but does not enforce a duplicate, creates two attempts, records a direct move to Applied with approval, and shows truthful history. Another tab sees the corrected Job and cannot apply a new status action from its stale view. No provider calls are made.

#### T1 — Local workspace and ownership foundation

- [ ] **Do:** Bootstrap the backend, PostgreSQL/Flyway, loopback Compose and shared HTTP/ownership seams; publish the first OpenAPI artifact and workspace status.
- **Consumes:** Spec §§5–6 and shared execution contracts above.
- **Produces:** `CurrentUser.userId()`, stable local user seed, `OwnerWorkGate`, coded Problem Details and `/workspace`/`/openapi.yaml`. Maven and Testcontainers harness; single-app deployment shape for T2.
- **Acceptance:** Fresh boot and restart reuse one default user; changing only the test identity seam resolves a second identity. Owned queries do not use a default-user constant. Workspace booted with no provider credentials works. Contract errors have machine codes and no domain display copy. PostgreSQL and CV volume are not published to the network; credentials are excluded from git and logs.
- **Blocked by:** —
- **Plan mode:** high
- **TDD suitable:** partial — test identity resolution, bootstrap invariant and HTTP behavior; verify static tooling/Compose wiring separately.
- **Verification:** `./mvnw verify` with real PostgreSQL integration; from repo root, `docker compose config --quiet` and fresh `docker compose up --build` smoke.

#### T2 — Browser shell, generated client and translation checks

- [ ] **Do:** Serve the React build at the same origin and establish navigation, local/model status, reusable states, locale/message formatting and automated catalog checks.
- **Consumes:** T1 workspace/status/error contract and published OpenAPI artifact. UI brief §§1.1–1.5.
- **Produces:** Typed same-origin `api`, translation helpers, app shell/feature mount points; npm scripts `generate:api`, `check:catalogs`, `check`, `test` and `test:e2e` (browser suite populated in slices).
- **Acceptance:** Generated output is reproducible and build-drift checked. Catalog check fails on missing keys, invalid ICU and uncataloged visible strings (including accessible labels and errors); test positive and negative fixtures. Long messages/pseudo-locale and CJK display do not clip key content. Effective locale falls back to English, stays client-side, and never changes source text. Model status is accurate and bottom-right space remains empty. First-run disclosure explains local storage, what each optional model action sends, and that provider retention is not governed by local deletion; dismissal does not gate Job entry.
- **Blocked by:** T1
- **Plan mode:** medium — settle the static enforcement path for JSX and accessibility attributes plus ID/placeholder checks.
- **TDD suitable:** partial — test localization, guard behavior and state rendering; verify visual quality and static scaffolding separately.
- **Verification:** `npm run check`, `npm test`; open the served shell with long messages and a no-model state and verify keyboard navigation and responsive readability.

#### T3 — Model-free Job intake and correction

- [ ] **Do:** Deliver Jobs home and Job detail with paste, manual entry, local duplicate warning and field corrections.
- **Consumes:** T1 ownership and API errors; T2 generated client, code-to-message and shell contracts.
- **Produces:** `JobService.find/list/requirementsSnapshot`; owner-scoped raw, sanitized and structured views, stable requirement IDs and field origins; `/jobs` operations, with active/foreign relationship checks added alongside tracker integration in T4.
- **Acceptance:** Source text round-trips unchanged, including EN/ZH and line breaks. Source link is never fetched. Duplicate normalization warns but never blocks creation and cannot disclose another Candidate's Job. Sanitization excludes recognized apparent model instructions and control/zero-width characters from the outbound copy; raw is unaffected. Manual fields may be incomplete, corrected and read back; no call on paste/save/edit/delete. Removal asks confirmation and returns the same unavailable result for missing and foreign Jobs.
- **Blocked by:** T1, T2
- **Plan mode:** medium — define duplicate normalization and original-span representation for sanitization warnings.
- **TDD suitable:** partial — test storage, transformation, API and UI interactions; verify visual layout separately.
- **Verification:** `./mvnw verify` and `npm test`; browser paste and manual-add smoke with a UTF-8 fixture and a possible duplicate.

#### T4 — Attempts, confirmation and replay-safe history

- [ ] **Do:** Deliver list/detail and status actions for independent Application attempts, including a server-verified Applied confirmation.
- **Consumes:** T3 owned `JobSummary`/Job references, T1 transaction/authorship seams, T2 browser integration.
- **Produces:** Application endpoints and `StatusActionResult`, append-only events, `ActionConfirmation` issue/verify contract with local interactive issuance for other consequential operations. Extend T3 removal with the `JOB_HAS_APPLICATIONS` guard.
- **Acceptance:** Many attempts per Job; Jobs can exist without one; only the current corrected Job fields appear. Deadline sort/filter and overdue/upcoming presentation work; no notifications. Direct moves in any order and corrections show actual from/to, time and note; `applied` without a valid confirmation does not write. Lost response → later transition → retry acknowledges original event and returns current status, without extra event or fresh confirmation. A truly new stale action (even after status changes away/back) returns current view; concurrent duplicate replay, reused key with changed fields, foreign Job and forced history failure do not partially write. No CV submitted is representable until T7 adds the picker/pin.
- **Blocked by:** T3
- **Plan mode:** high
- **TDD suitable:** partial — test confirmations, state/replay and UI behavior; verify tracker visual states separately.
- **Verification:** `./mvnw verify`, `npm test`, and the model-free browser exit for Slice 1.

### Slice 2 — Explain Eligibility and Preference Match locally

**Exit:** In the no-model browser, use a representative HK graduate Job and edit Candidate facts. See advisory pass/conflict/unknown with a visible basis and a named graduation reference date, separate preferences, and an unchanged ability to track the Application. Verify an assessment-date fallback across HK midnight in integration tests.

#### T5 — Candidate Profile and explicit self-reporting

- [ ] **Do:** Deliver Candidate Profile UI and API with independently optional facts, explicit situation shortcuts and separate preferences.
- **Consumes:** T1 owner/problem endpoints, T2 catalog and shell; [ADR-0003](../../adr/0003-separate-advisory-eligibility-from-preferences.md).
- **Produces:** `ProfileService.get/patch/applyWorkRightsStatement`; typed Profile snapshot with three HK work-rights facts, date precision/status, experience months, language levels and preferences.
- **Acceptance:** Empty or Not sure is unknown, zero months is known, and residency or visa notes alone never populate Work Permission or Sponsorship to Start. Every shortcut has a whole English statement and only records its stated facts; if switching to a statement whose third fact is not stated, the UI prompts rather than infers (test explicit clears independently). Expected does not become completed when the date passes; no CV inference, Career Stage or required Profile completion. Notes are visibly excluded from Eligibility.
- **Blocked by:** T1, T2
- **Plan mode:** medium — pin the statement-to-field truth table and omission/explicit-clear semantics.
- **TDD suitable:** partial — test data mapping, persistence and form behavior; verify layout and wording separately.
- **Verification:** `./mvnw verify`, `npm test`; exercise every situation and separate answer in the UI against the same truth table.

#### T6 — Advisory checks and separate preferences

- [ ] **Do:** Build the versioned comparison/recognition rules and render live Eligibility and Preference Match with basis and source in Job views.
- **Consumes:** T3 original Job and typed conditions, T5 Profile snapshot, T2 catalog, initial rules above.
- **Produces:** `MatchService.get(jobId)`, `ConditionRecognizer`, versioned rule/basis codes, and deterministic Job-list summaries. T10 feeds verified extracted conditions into the same recognizer; T11 adds the fit portion of `MatchView`.
- **Acceptance:** Cover each rule family and near miss above: restricted permission, existing/future sponsorship distinction, missing/incomparable language, newer master's vs older bachelor's with and without required level, allowed/forbidden expected date, unknown event date, HK midnight, month-only straddling, inclusive cap and incomparable scope. Emit coded reasons, comparison values, and the Job quote/ref date and basis where available. Preferences remain informational; no hard eligibility gate. Job/Profile edits or rollover refresh locally with no provider I/O. The Candidate can resolve supported missing facts on the Job page through the Profile API.
- **Blocked by:** T3, T5
- **Plan mode:** high
- **TDD suitable:** partial — strict rule, freshness, API and component tests; manual advisory/visual state review.
- **Verification:** `./mvnw verify`, `npm test`; exercise Slice 2 exit with Job/Profile edits and an injected HK clock.

### Slice 3 — Manage CV Versions and approve Evidence Items

**Exit:** With the test provider, upload a supported CV (no call), explicitly request suggestions, edit and confirm one, and pin the actual submitted CV to an attempt. Delete that CV with confirmation, interrupt cleanup and restart: bytes stay inaccessible, a history marker survives, and Confirmed Evidence remains. With no provider, manual evidence entry and local CV/archive operations still work.

#### T7 — Local CV lifecycle and submitted-version pinning

- [ ] **Do:** Store and parse uploads locally, expose version/default/archive/deletion actions and integrate immutable submitted-version references with Applications.
- **Consumes:** T1 owner/gate/storage deployment, T4 Application and approval contract, T2 client/catalog.
- **Produces:** `CvFileStore`, `CvTextExtractor`, `CvService` lifecycle/read and publication guard; CV APIs/UI, plus submitted CV pin on the Application API/UI. T9 adds Evidence cleanup to CV deletion.
- **Acceptance:** PDF/DOC/DOCX fixtures preserve exact input bytes; reject unsupported/oversized files cleanly, bound parser memory/time/output and temporary files, and retain valid low/no-text uploads with a manual-evidence hint. Separate immutable content from editable label/default; archive is default removal, not deletion. Changes to default never mutate existing pins; unknown stays unknown. CV parent and Application pins enforce owner scope; deletion enters persisted pending immediately, clears selection, is restartable across partial cleanup and shows deleted only after both original and extracted text are absent. No upload/metadata/provider side effect. Confirmed removal is a dedicated action described before submission.
- **Blocked by:** T4
- **Plan mode:** high
- **TDD suitable:** partial — test file ownership, content/lifecycle, cleanup failures and component states; verify visual treatment and Compose volume wiring separately.
- **Verification:** `./mvnw verify` with filesystem fault/restart fixtures and two Candidates; `npm test`; Compose restart smoke with pending CV and a pinned Application.

#### T8 — Task-shaped, explicitly authorized provider gateway

- [ ] **Do:** Deliver the shared model gateway, metadata-only call tracing, bounded retries and the Claude adapter behind a fake provider seam.
- **Consumes:** T1 workspace codes and owner epoch, T4 confirmation issuer/verifier; provider decision above.
- **Produces:** `LlmGateway.extractJob`, `suggestEvidence`, `mapRequirements`; typed input/output/error and `availability()`; per-attempt log DTO and versioned prompts/schemas. Task callers still own domain validation/publication.
- **Acceptance:** No key disables model actions without a connection attempt; enabled adapter uses only configured credentials/model. Reject missing/mismatched confirmation or disallowed retry, and never log content, secrets or provider error bodies. Verify first attempt, bounded invalid/retryable failures, timeout, refusal/truncation, schema handling and metadata for every attempt using fake/recorded responses and a local SDK transport fixture. Use only the task-specific minimized payload. Prompts ask for English notes, treat inputs as untrusted data, and never request executable actions.
- **Blocked by:** T4
- **Plan mode:** high
- **TDD suitable:** yes
- **Verification:** `./mvnw verify` with no live requests and the production SDK exercised against a local fixture; verify no outbound provider call in no-key mode.

#### T9 — Evidence Library, CV suggestions and guarded publication

- [ ] **Do:** Deliver manual Evidence Items, review/withdrawal and explicit CV suggestions with provenance and deletion-safe publication.
- **Consumes:** T7 eligible text snapshot, `publishIfAvailable` and cleanup hook; T8 `suggestEvidence`; T2 review/action presentation.
- **Produces:** Evidence operations and review UI, `EvidenceService.confirmedSnapshot()` → `{revision, items}`, and the evidence-side CV cleanup operation.
- **Acceptance:** CV upload sends nothing; suggestion sends only admitted extracted text after disclosure, not the file or unrelated data. Low/no text stays manual. Suggested Items never enter fit; confirm/edit-and-confirm/reject/withdraw are explicit and owner scoped. Confirmed items survive CV deletion; unconfirmed CV-derived items do not leak while pending. A late reply during/after deletion creates no suggestions or content and cannot make new attempts after the gate closes. Increment confirmed revision only when the fit input actually changes; retries/failures do not silently create Confirmed Evidence.
- **Blocked by:** T7, T8
- **Plan mode:** high
- **TDD suitable:** partial — strict behavior and race tests; manually verify review ergonomics and disclosure copy.
- **Verification:** `./mvnw verify`, `npm test`, and fake-provider Slice 3 browser exit including CV deletion and Evidence survival.

### Slice 4 — Review extracted Job fields and see Evidence Fit

**Exit:** In the fake-provider workspace, explicitly extract a mixed-language Job, follow a verified quote, correct a field, and request a requirement-by-requirement fit mapping. Invalid evidence becomes Unable to assess. An input edit stales a previous result; a late reply never replaces a newer one or causes another call.

#### T10 — Explicit Job extraction and quote review

- [ ] **Do:** Deliver user-triggered extraction, original-source highlighting and safe merge into the saved Job.
- **Consumes:** T3 Job text/field origin, T6 quote recognition/comparison, T8 `extractJob`, T2 component/catalog contract and representative extraction fixtures above.
- **Produces:** `/jobs/{id}/extraction`, `SourceQuoteVerifier`, and review DTO with `origin`, verification state and original-text span when verified.
- **Acceptance:** Only the extraction action sends sanitized Job text. Poster vs Hiring Company is separated if supported, otherwise unknown; no fabricated fields. A non-verbatim quote or a verbatim but unsupported/contradictory quote cannot establish extracted Eligibility. Mixed-script, punctuation, Unicode offsets and repeated quotes are rendered against original text; unverified quotes get no false highlight. Manual or user-corrected fields do not get overwritten, including in-flight corrections. Exhausted retries keep the Job available for manual review; applications show the corrected Job.
- **Blocked by:** T3, T6, T8
- **Plan mode:** high
- **TDD suitable:** partial — strict validation/merge/API and review component tests; visual quote review separately.
- **Verification:** `./mvnw verify`, `npm test`, representative EN/Traditional Chinese/mixed fixture checks with fake outputs. No live run until explicitly authorized.

#### T11 — Evidence Fit with revision-safe publication

- [ ] **Do:** Map Job Requirements to Confirmed Evidence on explicit request; validate citations by code and prevent obsolete publication.
- **Consumes:** T3 Job Requirements snapshot, T6 `MatchView`, T9 Confirmed Evidence snapshot/revision, T8 `mapRequirements`, T2 catalog/client. Does not require extracted Job fields: manual requirements use the same contract.
- **Produces:** Fit refresh endpoint, stored fit/attempt metadata tied to `FitInputRevision` and refresh sequence; requirement-level states and stale/refresh UI. Clean up fit records atomically when T3 deletes a Job.
- **Acceptance:** Assess Candidate evidence, not a CV. Each current mapping has `direct`, `transferable`, genuine `none`, or `unable_to_assess`; direct/transferable need valid cited IDs. Missing requirements/evidence, missing or malformed rows, provider failure and invalid/foreign/unconfirmed citations cannot create fabricated `none`. Changing a relevant input stales prior results without a call. Withdraw/edit evidence or edit requirements mid-flight; an obsolete result retains only call metadata. Two overlapping requests (even the same revision) cannot let the older publication replace a newer admitted assessment. Separate advisory and preference results remain available in all states. No score, percentage, or band in API or UI.
- **Blocked by:** T3, T6, T8, T9
- **Plan mode:** high
- **TDD suitable:** partial — test snapshots, concurrency, validation and state behavior; verify visual scanning and navigation to citations separately.
- **Verification:** `./mvnw verify` with blocked fake replies/transaction races, `npm test`, and fake-provider Slice 4 browser exit.

### Slice 5 — Data controls and release verification

**Exit:** A fresh local checkout starts with one Compose command after documented setup. A synthetic Candidate completes the full flow, exports valid JSON and the unchanged available CV files, and can delete all local Candidate data. Repeat the no-model flow without external requests and verify restart recovery without a live key.

#### T12 — Portable export and recoverable delete-all

- [ ] **Do:** Expose API and minimal settings for portable export and explicit, restart-safe deletion of all local Candidate data.
- **Consumes:** T1 owner/workspace epoch, T4 approval, T7 file access and cleanup, all public domain views from T3–T11, T2 catalog and same-origin client.
- **Produces:** ZIP v1 contract and export/delete-all operations; owner-wide purge gate and startup recovery. Eligible exports contain stable resource IDs, JSON and binary CV bytes where available, never an import/restore entrypoint.
- **Acceptance:** Only current Candidate records are exported; include metadata and minimal markers, not pending CV files/text, secrets, staging artifacts, or provider bodies. A download begun after deletion acceptance excludes pending content; test overlapping export/delete admission and bound already-admitted streams. Delete-all needs explicit backend-verified intent, closes reads/writes/provider admissions, resumes after simulated interruption, clears database rows, app-managed files, logs/markers and any temporary export or upload state. Late work cannot re-create rows or call metadata after purge. State what local deletion cannot retract; another Candidate remains untouched. Start clean without rebuilding the whole deployment.
- **Blocked by:** T3, T4, T5, T6, T7, T8, T9, T10, T11
- **Plan mode:** high
- **TDD suitable:** partial — test ownership/export/recovery/races and interaction states; manually verify ZIP portability and destructive-action UX.
- **Verification:** `./mvnw verify`, `npm test`; inspect ZIP with a standard archive reader and simulate interruption plus restart on a disposable workspace.

#### T13 — Release acceptance and operator instructions

- [ ] **Do:** Run and document integrated release checks and verify the UI brief against the running app. Review the first-run disclosure from T2 and document privacy and setup in the README.
- **Consumes:** T10/T11 integrated review and assessment, T12 data controls, T1/T2 startup and test harness from prior slices.
- **Produces:** Verified startup/runbook, named acceptance evidence for each spec §13 criterion, and reproducible browser acceptance fixtures. Populate release-level test orchestration from earlier slice checks; do not add new behavior in this task.
- **Acceptance:** Clean checkout starts without a model; run no-model manual track, fake-provider paste-to-tracked-application and full CV → confirmed evidence → assessment → tracked attempt flow. Exercise stale state, duplicate replay, restart/deletion and ownership coverage. Check keyboard navigation, narrow-window readability, CJK text and longest messages. First run and README explain local storage, per-action outbound payload/provider, local deployment boundary, no telemetry, export limits and provider retention. Run extraction quality against the real model only as a separate, authorized operation.
- **Blocked by:** T12
- **Plan mode:** skip
- **TDD suitable:** no — this is acceptance orchestration, documentation and verification of implemented behavior. Route any defects through the owning task's test-first policy before closing release.
- **Verification:** Clean `docker compose up --build`; `./mvnw verify`, `npm run check`, `npm test`, and `npm run test:e2e`; record the five slice exits plus spec §13 outcomes. Do not use real CVs, keys or postings for normal release checks.

## Plan changelog

| Date | Change | Kind |
|---|---|---|
| 2026-11-23 | Created the type-1 plan; proposed stack pins, API, five delivery slices and T1–T13. | Initial |

Record equivalent implementation discoveries (including moved files) here and continue. For task splits/merges, partition acceptance, assign replacement IDs, and rewire downstream dependencies before work begins. If behavior, shared contracts, dependencies, verification policy or risk changes materially, update this plan and get agreement before continuing.
