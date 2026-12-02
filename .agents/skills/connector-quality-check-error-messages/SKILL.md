---
name: connector-quality-check-error-messages
description: Use when checking that the most common connector failures (missing bucket, wrong region, bad credentials, missing permission, not-found resource, invalid input, timeout) produce clear, actionable incident messages in Operate. Provokes each failure on the local runtime and grades the message.
---

# Connector quality check: incident messages

Uses the `test-connector` skill for secrets, the canary, BPMN structure, deploying and incident lookup. Its rules apply: never read or print secret values, never create or touch resources other than those in the table row.

## 1. Choose the pitfalls

Take at least 5 from this list, plus any the connector's code handles specially (grep its exceptions and error codes). Skip those that cannot be provoked safely.

| Pitfall | How to provoke it (BPMN input change only) |
|---|---|
| Resource does not exist | Point the name/ARN/URL at a name that cannot exist, e.g. `<resource>-does-not-exist-<random>` |
| Wrong region / host | Change region or base URL to another valid one |
| Bad credentials | Put a **literal fake** value in the credential field. Never alter or replace the Vault secret |
| Missing permission | Only if the table row names a second, restricted credential. Otherwise note "not provoked" |
| Invalid input | Empty required field, malformed JSON, wrong type, oversized payload |
| Service rejects the request | Operation-specific 4xx (duplicate key, bad filter) |
| Timeout / unreachable | Unroutable host on localhost-only services |

Never run a destructive operation against a resource you did not create in this test.

For each chosen pitfall, find where the connector produces its error: grep the module for the exceptions it throws or catches and for any error mapping. Note `file:line`; the report's suggested fix points there. If nothing maps it, the SDK exception reaches the incident unchanged.

## 2. Run and read

Run each case as its own BPMN, changing one input (start from the BPMNs in `connector-quality-check/<connector>/bpmn/` if they exist, else build them). Set `retries="0"` on the task definition so the incident appears at once. Read the message from `POST /v2/incidents/search` and the error type/code.

**Retry check (required, observed not inferred).** Run the bad-credentials case and the missing-resource case once more with the template's default retries. Record the seconds until the incident appears and compare with the same case at `retries="0"`. If it is slower by roughly the template's retry backoff or more, the error is being retried: a finding, because these errors cannot succeed on retry.

**Cleanup (required).** Cancel every instance you started. Then try `POST /v2/resources/<processDefinitionKey>/deletion` for each definition you deployed. Delete only definitions you deployed in this run, and never `secret-canary`. Deleted definitions still appear in `/v2/process-definitions/search` and in incident searches, so ignore entries whose `state` is `DELETED`, and verify yours reach that state. List in the report every definition id that is not.

## 3. Grade each message

PASS only if all hold:
- names the **cause** in plain words ("bucket `x` does not exist"), not just the SDK exception class or an HTTP status;
- names the **property or resource** involved, so the user knows what to edit;
- hints the **fix** or the next place to look (permission name, region, docs anchor);
- shows no stack trace dump, no secret, no token, no full request body with credentials;
- uses an error code or type stable enough to match with `errorExpression` (a `bpmnError`/`ConnectorException` code, not a free-text message).

If a retried failure was expected to be a non-retryable error (or the opposite), that is a finding.

## Report

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in exactly this format:

```
## Error messages
- 🔴|🟠|🟡 **<pitfall>**: <one sentence> (`<file:line>`), message: "<short quote without request ids>"
  Fix: <improved message text>
```

Findings only: the list of pitfalls provoked goes in your chat reply, not in the section, with every untested one written as `⚪ Not tested: <pitfall> (<why it could not be provoked>)`. Never cite BPMN files or instance ids. One entry per pitfall that fails; a problem shared by several pitfalls (for example no stable error code) is one entry. Severity: high = the message hides the cause or leaks a secret; medium = cause visible but no resource or fix hint; low = wording. Suggested fix is the improved message text and where it is thrown.
