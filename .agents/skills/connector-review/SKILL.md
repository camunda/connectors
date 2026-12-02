---
name: connector-review
description: Use when a connector should be reviewed end to end before a release or after big changes - tested, easy to set up, docs current and complete, secure, simple, and with good incident messages. Runs the connector-review-* step skills and merges their findings into one report.
---

# Connector review (orchestrator)

Reports only. Never edit code, templates or docs, never open PRs. The developer decides what to fix from the report.

## Inputs

Ask once if missing: the **connector name** (a row in `docs/how-to-test-a-connector.md`) and the path of the **camunda-docs checkout** (commonly `~/Documents/camunda-docs`). Resolve the connector's module under `connectors/**` and its element template under `element-templates/`.

## Report

Each step writes its own file `<scratchpad>/connector-review/<connector>/sections/<NN>-<step>.md` (no shared file, so parallel steps cannot race). When all steps are done, concatenate the sections in the report order given under "Order in the report" into `connector-review-report.md` in the connector's module folder (for example `connectors/aws/aws-s3/`); the sections stay in the scratchpad. Each section has this format (every step skill uses it):

```
## <step name>
- 🔴|🟠|🟡 **<short title>**: <one sentence: what is wrong and what it means for the user> (`<file:line>`)
  Fix: <one line>
```

Write for a developer who skims. Rules:
- One finding is at most two lines. Evidence is a code location or docs page, plus at most one short quoted message when the wording is the finding. No request ids, payloads, test data, long quotes.
- Never reference scratchpad files, BPMN files or instance ids: the reader cannot open them.
- Headings carry no status, and the report has no summary table.
- The report contains only findings. No lists of tested paths, no ✅ or ⚪ lines, no sentences about what passed or matched. A step without findings gets no section.
- Fold related findings into one entry (for example five fields without a description is one finding that names the fields).
- Leave out engine cleanup notes, assumptions and anything not tested. They belong in the chat reply, not the report.

Severity, for every step including ponytail (re-rate its findings when merging): 🔴 **high** = users get a wrong result, lose data, leak a secret, cannot complete setup, or the runtime is harmed; 🟠 **medium** = works but is misleading, slow or hard; 🟡 **low** = polish. When several steps report the same defect, keep one entry with the highest rating that fits this rubric.

⛔ A step that could not run has a section with one sentence starting `⛔ Blocked:` that says why. It is never silently skipped or counted as PASS.

The two docs steps (`connector-review-docs-currency` and `connector-review-docs-completeness`) form one section `## Docs` with the findings of both, most severe first.

## Order in the report

The report order is by risk first, then by how soon a developer acts. It is independent of the run order below:

1. `## Security`
2. `## Functional test`
3. `## Ponytail review`
4. `## Error messages`
5. `## Setup ease`
6. `## Docs` (docs currency and docs completeness together)

## Steps, in run order

1. `connector-review-functional-test` — runs first; later steps reuse its BPMNs and runtime.
2. `connector-review-setup-ease`
3. `connector-review-docs-currency`
4. `connector-review-docs-completeness`
5. `connector-review-error-messages` — needs the runtime from step 1.
6. `connector-review-security`
7. `ponytail:ponytail-review` on the connector module. Invoke the skill directly and copy its findings into the report in the format above.

Steps 2–4, 6 and 7 only read files and are independent: run them as parallel subagents once step 1 is done. Steps 1 and 5 need the single local runtime, so run them one after the other in the main session.

## Finish

Start `connector-review-report.md` with the title and the legend line `🔴 high · 🟠 medium · 🟡 low`. In the chat reply give the report path, one line per step with its count of 🔴 🟠 🟡 (or "blocked"), the 🔴 findings, and what was tested and what was not. Write everything that was not tested as `⚪ Not tested: <what> (<what it would need>)`; the words "Not tested" are mandatory, the circle alone is not enough. Bad: `⚪ Default credentials chain, saved AWS credential (no setup available)`. Good: `⚪ Not tested: default credentials chain (needs a runtime with an AWS role), saved AWS credential (none set up)`. Do not paste the whole report.
