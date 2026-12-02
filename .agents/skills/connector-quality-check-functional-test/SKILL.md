---
name: connector-quality-check-functional-test
description: Use when a connector quality check needs proof that every operation of the connector works against the real service, via the local runtime with Vault secrets. Builds on the test-connector skill and covers each operation, not just one happy path.
---

# Connector quality check: functional test

Use the `test-connector` skill for everything about secrets, the canary, BPMN structure and deploying. Its rules apply unchanged: never read or print secret values, never start the runtime yourself, use only the resources named in the table row.

## Procedure

1. List the connector's operations from its element template (every value of the operation/type dropdown, each with its required inputs).
2. For each operation, build and run one BPMN (via `test-connector` step 2–3) with the smallest valid input. Assert on the result variable, not only on `COMPLETED`.
3. Where the operation needs state (read after write, delete after create), chain it in the same BPMN and clean up what you created.
4. For each authentication type in the template, run one operation if the row's secrets allow it. Otherwise record it as not covered.
5. Keep every BPMN in the scratchpad under `connector-quality-check/<connector>/bpmn/`; `connector-quality-check-error-messages` reuses them.

Row status ⏳ or 💳 in the table, or missing secrets: status BLOCKED with the reason from the Notes.

## Report

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in the finding format of `connector-quality-check`: `- 🔴|🟠|🟡 **<title>**: <one sentence> (`file:line`)` then an indented `Fix:` line. At most two lines per finding, no references to scratchpad or BPMN files, no request ids or test data. 🔴 = high, 🟠 = medium, 🟡 = low. A failing operation or path is a finding.

Findings only: the list of paths that worked and the ones that were not tested goes in your chat reply, not in the section. Write each untested path as `⚪ Not tested: <what> (<what it would need>)`, for example `⚪ Not tested: default credentials chain (needs a runtime with an AWS role), saved AWS credential (none set up)`. "Not tested" is mandatory.
