---
name: connector-quality-check-docs-completeness
description: Use when checking that a connector's docs contain what users need to get it working - required service permissions or roles, authentication options, required resources, limits, error codes, and common pitfalls. Complements docs-currency, which checks accuracy.
---

# Connector quality check: docs are complete

Currency asks "is it correct". This step asks "is the important thing there at all". Derive what is needed from the **code**, then look for it in the docs page (camunda-docs checkout, `docs/components/connectors/out-of-the-box-connectors/<connector>.md`).

## Procedure

1. **Permissions.** Find every SDK/API call the connector makes (client method calls in the module and in the shared base module it extends, which also decides the auth types and credential handling). Map each to the permission the service needs: IAM actions, OAuth scopes, API roles, DB grants, repository access levels. Check the docs list the **minimum** set, per operation, and say what happens without it.
2. **Authentication.** Every auth type in the template is documented, with where to create the credential and what type of principal (service user, app, token) to create.
3. **Required resources.** Things that must exist beforehand (bucket, queue, table, topic, region, enabled API) are stated.
4. **Behaviour users trip on:** size and rate limits, timeouts, retries, pagination, idempotency, what the result variable contains, what is returned on empty results.
5. **Errors.** Error codes the connector throws (`ConnectorException` codes, `bpmnError` usage) are listed with cause and fix, and the docs show how to handle them with `errorExpression`.
6. **Pitfalls.** The most common failure modes (missing resource, wrong region, bad credentials, missing permission, invalid input) have a short troubleshooting note. Take them from the code and from `sections/` if an error-messages file already exists, but never wait for it.
7. **Example.** At least one working end-to-end example for the most common operation.
8. **Setup hurdles.** List the three hardest things a first-time user must do outside the connector (create the IAM role or OAuth app, get admin consent, enable an API, request a quota or approval). Check each is documented with where to click or what to run. If the functional-test step hit a setup problem (`sections/` or its BPMN notes), include it, but never wait for it. Anything that comes only from service knowledge follows the `verify` rule below.

## Report

Mark every claim in a finding as `from code` (cite file:line) or `AWS/service knowledge, verify` (cite nothing you did not read). The second kind is never `high` until verified against the service's own docs.

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in the finding format of `connector-quality-check`: `- 🔴|🟠|🟡 **<title>**: <one sentence> (`file:line`)` then an indented `Fix:` line. At most two lines per finding, no references to scratchpad or BPMN files, no request ids or test data. 🔴 = high, 🟠 = medium, 🟡 = low. High = a required permission, resource or auth step is not documented; medium = missing limits, error codes or example; low = pitfalls and nice-to-haves. Put the derived minimum permission list in the evidence so the docs author can paste it.
