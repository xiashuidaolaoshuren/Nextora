# UI Brief

**Status:** Living document. Created 2026-11-20 for the workspace core; later sub-projects add their own sections. Rewritten on 2026-11-21 to state goals and rules instead of prescribing controls and wording.
**Audience:** The author, and design tools (for example OpenDesign) that produce a prototype from it.
**Reference:** [LuJie CareerKit UI digest](../research/lujie-careerkit-ui-digest.md) for layout ideas.
**Prototype:** [workspace-core.html](prototype/workspace-core.html), a clickable prototype of Part 2 (Workspace core). Its history and known gaps are in [prototype notes](prototype-notes.md), which are not part of the brief.

## How to use this brief

- **Behavior lives in the specs.** This brief says what each screen is for, which rules it must make visible, and what good looks like. If it disagrees with a spec, the spec wins and this brief is fixed.
- **Each screen has three parts.** *Purpose:* what the Candidate gets done there. *Must:* rules from the spec that the design has to show; they are not negotiable. *Aim:* experience goals to design toward. Everything else, including layout, controls, component choice and wording, is the designer's call.
- **Fixed text** is limited to the strings marked *fixed* in section 1.5. Other wording is free, but must follow the tone in section 1.1 and the state wording rules in section 1.4. Write each message as a whole sentence, not pieces joined in code, so it can be translated (spec §9.1).
- **The coverage checklist** (section 2.7) is for reviewing a generated prototype, not a layout instruction.
- It never defines data fields or API shapes.
- To brief a design tool, give it Part 1 plus one section of Part 2.

---

# Part 1. Foundations

## 1.1 Tone

Warm, calm and low-density. A job search is stressful, so the interface should feel supportive without hiding information. Wording is plain and kind, and never alarming. Example: *"Unknown. We won't guess. Add your languages to check this."*

Style follows the LuJie reference: warm off-white surfaces, white cards with thin borders and rounded corners, generous spacing, serif page titles with a one-line description under each, small sans-serif body text, one dark primary button per page. Light theme first; a dark theme is later.

## 1.2 Tokens (starting values, adjust in the prototype)

| Token | Use | Starting value |
|---|---|---|
| `surface` | Page background | warm off-white `#FAF8F5` |
| `surface-sidebar` | Sidebar | warm light grey `#F2EFEA` |
| `card` | Cards, panels | white with a 1px `#E6E1DA` border |
| `ink` / `ink-muted` | Text | `#1F1D1A` / `#6B655D` |
| `accent` | Primary buttons, selected nav | deep warm ink `#2B2723` |
| `state-pass` | Pass, confirmed, direct | green `#2F7D5B` on tint `#E6F2EC` |
| `state-conflict` | Fail, conflict | rose `#B4435A` on tint `#F8E7EB` |
| `state-unknown` | Unknown, unable to assess | neutral grey `#6B655D` on tint `#EEEBE6` |
| `state-stale` | Stale, needs refresh | amber `#A8660F` on tint `#FBEFD9` |
| `state-pending` | Deletion pending, in progress | blue-grey `#476A8C` on tint `#E7EEF5`, striped or animated |
| `state-transfer` | Transferable support | teal `#2C7A7B` on tint `#E3F1F1` |

State colours are semantic. They are never used for decoration or for anything outside their meaning (an overdue deadline is not "stale"), and their tints are stronger than any decorative pastel on the page. Never rely on colour alone: every state also has an icon and a text label.

## 1.3 App shell

- **Navigation** in two groups: *Workflow* (Jobs, Applications) and *Your records* (Evidence, CVs, Profile). Jobs is the home page.
- **Always visible:** where data lives and the model status, for example "Stored on this computer · Claude ready", or that no model is set up, AI actions are off and everything else works.
- **Page header:** title and a one-line description; the primary action is easy to find.
- **The bottom-right corner is kept empty.** It is reserved for the later agent.
- **Language:** English only for now, so no language switch is shown. The design is made for translation (spec §9.1): leave room for a switch in the sidebar footer or a settings page later, never in the bottom-right corner, and let text grow, including Chinese, without breaking layouts.
- Out of the shell: recycle bin (Archive and permanent delete cover it), charts and conversion rates.

## 1.4 State semantics

These states mean the same thing on every screen and always look the same. Spec: core §5, §7.5, §10.

| State | Colour | Wording rule |
|---|---|---|
| Pass | `state-pass` | Says the basis. Always labelled advisory. |
| Conflict | `state-conflict` | Shows the Job condition (with its source quote where available) and the profile value that contradicts it. Never used for a preference. |
| Unknown | `state-unknown` | Says why and, when the Candidate can resolve it, how. Never red, never described as a failure. |
| Stale | `state-stale` | Says what changed and offers an explicit refresh. A stale result is never displayed as current. |
| Pending | `state-pending` | Says what is in progress and that it survives a restart where the spec says so. |
| Unable to assess | `state-unknown` | Visibly different from None. Says why (invalid citation, provider failed) and offers a retry. |
| None (no support) | `state-unknown` | Only when the assessment ran and found no support. |
| Direct / Transferable | `state-pass` / `state-transfer` | Always with the cited evidence and a short note. |

No totals, scores, bands or percentages anywhere (ADR-0004).

## 1.5 Shared patterns

- **Model-action disclosure.** Every action that calls a model says what it does and, next to it, what is sent and to whom, before anything is sent. One click runs it. With no model, the action is disabled and says why. *Fixed text pattern:* "Sends: job text → Anthropic. Nothing is sent until you click." Spec: core §7.7, §11, ADR-0005.
- **Advisory label** on eligibility results. *Fixed text:* "Advisory. Not legal advice or a hiring decision."
- **Unknown is never guessed.** *Fixed text, used where an Unknown is explained:* "We won't guess."
- **Quote linking.** Any extracted field or condition with a source quote links to it, and following the link highlights the quote in the original text.
- **Field origin.** Extracted fields show where their value came from: *Extracted*, *You edited* or *Manual*, plus *Needs review* where it applies. Corrections are never overwritten by a later extraction.
- **Empty states** are short and friendly, with one clear next action.
- **Destructive actions.** Archive is the default removal. Permanent delete asks the user to type to confirm, and states its consequences first.
- **Sample data** is tagged "Sample". A way to clear sample data and to reset to first run exists (a prototype-only panel is fine).
- **Dates:** absolute dates, with relative hints for deadlines ("in 3 days", "overdue").
- **Saving:** records save as the user goes. Avoid separate Save, Confirm or Done steps unless the action is destructive or sends data to a model.

---

# Part 2. Screens

## Workspace core

Spec: [workspace core design](../superpowers/specs/2026-11-11-workspace-core-design.md). Desktop-first; mobile only needs to stay readable.

### 2.1 Jobs (home)

**Purpose:** see every job at a glance, know what needs attention next, and add a job.

**Must**
- Each job's eligibility is summarized as counts of conflicts and unknowns, and its Evidence Fit as *not run*, *current* or *stale*. Never a score.
- Show the hiring company, and the poster as well when it differs.
- A job can be added by pasting its text or entering it manually, with an optional source link that is never fetched. Saving sends nothing anywhere.
- Identical text warns and offers the existing job, but never blocks saving another.

**Aim**
- A first-time user can paste a job straight away; any setup guidance is helpful and dismissible, never a gate.
- Overdue and upcoming deadlines, evidence waiting for review, stale fit results and jobs needing review surface without searching.

### 2.2 Job page

**Purpose:** read the ad, check what was extracted from it, see how the Candidate matches, and track attempts at it.

**Must**
- The original text stays available beside the fields and results, unchanged. Text that looks like instructions to a model is marked as excluded from model input.
- Extraction is an explicit model action. If it fails, the job stays usable by manual entry, and the page says so.
- **Eligibility**, **Preferences** and **Evidence fit** are visibly separate. Preferences never look like pass or fail.
- Each eligibility check shows the Job condition (with its quote where available), the profile value used, and why it got its result.
- For a relative graduation window, show the date used and its source, including when it falls back to the assessment date. An expected graduation date never counts as a pass for a completed-graduation condition: it stays Unknown, with a note on what could change after graduating.
- Desired level is compared with the job's level as a preference, never inferred from graduation or work history.
- Evidence fit lists requirements, Must have before Nice to have, each with its support state, the cited evidence (each item can be opened) and a short note. A stale result never looks current; refreshing is an explicit model action.
- An Application can also be created without visiting the job page.

**Aim**
- An Unknown the Candidate can resolve is resolved where it appears: answering the missing profile fact on the job page updates the check immediately, without a trip to Profile.
- The match can be scanned in seconds: each result's reason fits on a short line, and detail is there for whoever wants it.

### 2.3 Applications

**Purpose:** track every attempt at every job, and its history.

**Must**
- Statuses never look like a fixed sequence. Any status can be chosen from any other, so no stepper or columns that imply order. Spec: core §7.6.
- History is append-only and shows the actual previous and new status, the time and any note. Corrections appear as visible events.
- The submitted CV is either a pinned version or "unknown".
- A change made from an out-of-date view is not applied; the user is told what changed. Repeating an action that already happened is acknowledged without creating a second event.

**Aim**
- Overdue and upcoming deadlines stand out (not in the stale colour).
- Updating a status, with an optional note, takes one or two clicks.

### 2.4 Evidence

**Purpose:** build the evidence library that Evidence fit draws on.

**Must**
- Only confirmed evidence is described as used in matching.
- Suggestions show where they came from (which CV version) and can be confirmed, edited then confirmed, or rejected.
- Evidence can be added by hand.

**Aim**
- Working through a batch of suggestions is quick and keeps the Candidate's place.

### 2.5 CVs

**Purpose:** keep CV versions, and turn a CV into evidence suggestions.

**Must**
- States are visible: Active, Archived, Default, Deleting… and Deleted.
- While deleting, the CV can't be opened or used, and the page says cleanup resumes after a restart. A deleted CV shows only a minimal marker and says that confirmed evidence was kept.
- When little or no text was found, say it may be a scanned PDF and point to adding evidence by hand.
- Suggesting evidence is an explicit model action. A suggestion that returns after deletion started is discarded.

**Aim**
- Uploading a new version and getting suggestions from it feels like one short flow.

### 2.6 Profile

**Purpose:** record the facts eligibility is checked against, and the Candidate's preferences.

**Must**
- An unanswered fact, or a **Not sure** answer, means Unknown in checks, never No. There is no separate "Not specified" state.
- **Right to work in Hong Kong** records three separate facts: whether the Candidate is a Hong Kong permanent resident; whether they can work in Hong Kong now (yes without restrictions, yes with restrictions, or no); and whether a new employer would need to apply for a work visa or approval before they start. A fact is saved only when the wording the Candidate picks states it outright. Residency alone never sets the other two. **Not sure** is available for the two work-rights facts. No jurisdiction picker.
- Personal notes (visa status, permission valid until, restrictions) are optional and clearly not used in checks.
- Education: repeatable degrees, each with a level and a completed or expected month and year. Total full-time work experience in years and months, where zero is a real answer distinct from blank. No career-stage label.
- Languages with levels.
- Preferences (districts, work modes, salary floor, target roles, desired level) read as information, never as requirements.

**Aim**
- Common right-to-work situations take one step, with no confirm or Done step beyond the answer itself. Once answered, the section reads as a short summary that is easy to change.
- Rare situations and personal notes don't crowd the common path.
- Instead of a generic completeness label, the page tells the Candidate which missing answers are currently causing Unknowns on their jobs.

### 2.7 Coverage checklist

Use this to review a generated prototype. Each state must be reachable or shown as a labelled variant.

| Screen | States |
|---|---|
| App shell | Model ready; no model |
| Jobs | First run; populated; needs attention empty and non-empty; duplicate-paste warning; needs-review job |
| Job: fields | Extracted; user-edited; manual; needs review; extraction running; extraction failed |
| Job: eligibility | Pass; conflict; unknown for each cause (missing profile fact, unrecognized condition, unverified quote, restricted permission, future sponsorship, expected graduation); relative graduation window with its reference date; an Unknown resolved in place |
| Job: fit | Not run; current; stale; refresh running; unable to assess (invalid citation); unable to assess (provider failed); none; direct; transferable |
| Applications | Empty; populated; overdue and upcoming deadlines; pinned CV; unknown CV; skipped-status history; correction event; out-of-date view notice; repeated-action acknowledgement |
| Evidence | To review; empty; confirmed; rejected; edit and confirm |
| CVs | Active; archived; default; deleting; deleted marker; no extractable text; suggestion running; suggestion discarded after deletion |
| Profile | Empty; partly filled; each common right-to-work situation; work rights answered separately, including restricted permission and Not sure |

### 2.8 Seed scenarios

Realistic Hong Kong content, written by the author or representative, with fictional employers and no copied postings:

- 4 jobs: one English, one Traditional Chinese, one mixed, one needing review. One has a poster that differs from the hiring company.
- 2 CV versions, plus a pending-deletion variant.
- Evidence in every state, including a suggestion from a CV and a manual item.
- Applications covering saved, applied, interviewing and rejected, with one that skipped a status and one correction event.
- One job with stale Evidence fit, one with an unable-to-assess row, and one with a conflict backed by a quote, reachable with the default sample profile.
- A graduate-trainee ad with an explicit graduation window or a mandatory full-time experience cap.
- A permanent-resident sample profile, and a variant with restricted permission. A possible future visa extension is not proof that sponsorship is needed to start.

### 2.9 Out of scope for this section

Export and delete-all screens, real eligibility rules, real file parsing, mobile polish beyond readability, a dark theme.
