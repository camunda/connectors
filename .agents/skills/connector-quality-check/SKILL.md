---
name: connector-quality-check
description: Use when a connector should be tested and reviewed end to end before a release or after big changes - works against the real service, easy to set up, docs current and complete, secure, simple, and with good incident messages. Runs the connector-quality-check-* step skills and merges their findings into one report.
---

# Connector quality check (orchestrator)

Reports only. Never edit code, templates or docs, never open PRs. The developer decides what to fix from the report.

## Inputs

Ask once if missing: the **connector name** (a row in `docs/how-to-test-a-connector.md`) and the path of the **camunda-docs checkout** (commonly `~/Documents/camunda-docs`). Resolve the connector's module under `connectors/**` and its element template under `element-templates/`.

## Report

Each step writes its own file `<scratchpad>/connector-quality-check/<connector>/sections/<NN>-<step>.md` (no shared file, so parallel steps cannot race). When all steps are done, concatenate the sections in the report order given under "Order in the report" into `connector-quality-check-report.md` in the connector's module folder (for example `connectors/aws/aws-s3/`); the sections stay in the scratchpad. Each section has this format (every step skill uses it):

The step skills write plain bullets (`- 🔴|🟠|🟡 **<title>**: <sentence> (`<file:line>`)` then an indented `Fix:` line). When you merge, turn each bullet into one table row, so every section looks like this:

**Principle: respect the reader's attention. Every sentence should earn its place.** If a sentence does not help the developer decide or act, cut it.

```
## <section name>

| Finding | Details | Status |
|---|---|---|
| 🟠 **ERR-2** Short title without a trailing period | One or two full sentences: what is wrong and what it means for the user (`file:line`).<br>**Fix:** one line | |
```

- **Finding**: severity emoji, bold ID, then the title.
- **Details**: complete sentences (never a fragment that only works after the title), the code location, then `<br>**Fix:**` and the fix. Escape a `|` as `\|`.
- **Status**: empty when the report is written. The developer, or a later fix run, writes `Done` or `Won't do`. Never delete a row once it exists.

Write for a developer who skims. Rules:
- One finding is one table row: keep Details to one or two sentences plus the fix. Evidence is a code location or docs page, plus at most one short quoted message when the wording is the finding. No request ids, payloads, test data, long quotes.
- Never reference scratchpad files, BPMN files or instance ids: the reader cannot open them.
- Headings carry no status, and the report has no summary table.
- The report contains only findings. No lists of tested paths, no ✅ or ⚪ lines, no sentences about what passed or matched. A step without findings gets no section.
- Fold related findings into one entry (for example five fields without a description is one finding that names the fields).
- Leave out engine cleanup notes, assumptions and anything not tested. They belong in the chat reply, not the report.

Severity, for every step including ponytail (re-rate its findings when merging): 🔴 **high** = users get a wrong result, lose data, leak a secret, cannot complete setup, or the runtime is harmed; 🟠 **medium** = works but is misleading, slow or hard; 🟡 **low** = polish. When several steps report the same defect, keep one entry with the highest rating that fits this rubric.

⛔ A step that could not run has a section with one sentence starting `⛔ Blocked:` that says why. It is never silently skipped or counted as PASS.

The two docs steps (`connector-quality-check-docs-currency` and `connector-quality-check-docs-completeness`) form one section `## Docs` with the findings of both, most severe first.

## Order in the report

The report order is by risk first, then by how soon a developer acts. It is independent of the run order below:

1. `## Security` (IDs `SEC-1`, `SEC-2`, ...)
2. `## Functional test` (`FUNC-n`)
3. `## Ponytail review` (`CODE-n`)
4. `## Error messages` (`ERR-n`)
5. `## Setup ease` (`SETUP-n`)
6. `## Feature gaps` (`GAP-n`)
7. `## Docs` (`DOCS-n`; docs currency and docs completeness together)

Every finding has an ID so it can be referenced ("fix ERR-2"). The step skills write findings without an ID, because they run in parallel; you add the IDs when you merge: the prefix of its section, numbered from 1 in the order the findings appear. IDs are fixed once the report is written. A later edit never renumbers; a new finding takes the next number and a removed one leaves a gap. The chat reply uses the same IDs.

## Steps, in run order

1. `connector-quality-check-functional-test` — runs first; later steps reuse its BPMNs and runtime.
2. `connector-quality-check-setup-ease`
3. `connector-quality-check-docs-currency`
4. `connector-quality-check-docs-completeness`
5. `connector-quality-check-error-messages` — needs the runtime from step 1.
6. `connector-quality-check-security`
7. `connector-quality-check-feature-gaps`
8. `ponytail:ponytail-review` on the connector module. Invoke the skill directly and copy its findings into the report in the format above.

Steps 2–4 and 6–8 only read files and are independent: run them as parallel subagents once step 1 is done. Steps 1 and 5 need the single local runtime, so run them one after the other in the main session.

## Finish

Start `connector-quality-check-report.md` with the title and the legend line `🔴 high · 🟠 medium · 🟡 low`. In the chat reply give the report path, one line per step with its count of 🔴 🟠 🟡 (or "blocked"), the 🔴 findings, and what was tested and what was not. Write everything that was not tested as `⚪ Not tested: <what> (<what it would need>)`; the words "Not tested" are mandatory, the circle alone is not enough. Bad: `⚪ Default credentials chain, saved AWS credential (no setup available)`. Good: `⚪ Not tested: default credentials chain (needs a runtime with an AWS role), saved AWS credential (none set up)`. Do not paste the whole report.
