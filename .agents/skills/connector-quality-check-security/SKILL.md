---
name: connector-quality-check-security
description: Use when a connector needs a security review for vulnerabilities - injection, SSRF, secret leakage, unsafe deserialization, path traversal, TLS and dependency issues. Runs the review on the Mythos model in a separate headless Claude Code process and verifies each finding before reporting it.
---

# Connector quality check: security

## 1. Scope

The connector module under `connectors/**`, its element template, and the shared code it calls for HTTP, auth and secrets (`connector-sdk`, `connectors-commons` and similar). Not the whole repo.

## 2. Run the review on Mythos

The review must run on the **Mythos** model (`claude-mythos-5-2`). Do not use the Agent tool for it: its `model` option does not list Mythos, and an override it does accept can be silently ignored (a subagent started with `model: "fable"` reported Sonnet). Start a separate headless Claude Code process instead, with read-only tools:

```
claude -p --model claude-mythos-5-2 --allowedTools "Read,Grep,Glob" --max-turns 40 < <prompt-file>
```

First confirm the model with a separate one-line call (the review itself does not reliably echo its model name):

```
claude -p --model claude-mythos-5-2 --allowedTools "" --max-turns 1 "Reply with one line only: the exact name and model ID of the model you are running as. Do not use any tools."
```

If that does not name Mythos, or the command fails (unknown model, no access), the step is ⛔ BLOCKED with that one reason. Never substitute another model.

Then write the prompt file in the scratchpad: the scope and the checklist below, asking it to cite `file:line` and a concrete input that triggers each issue. Run from the repo root.

Checklist for the prompt:

- user-controlled input in URLs, hosts, paths, SQL/NoSQL/LDAP/shell/expression queries, templates, headers (injection, SSRF to internal addresses and metadata endpoints, path traversal);
- secrets or tokens in logs, exception messages, incident text, result variables, or echoed request bodies;
- unsafe deserialization (polymorphic Jackson types, XML external entities, YAML);
- TLS validation disabled or downgraded, hostname checks skipped, credentials sent over plain HTTP;
- authentication flaws: tokens not scoped or refreshed, credentials reused across tenants, weak webhook signature checks (timing-unsafe compare, missing replay protection);
- resource exhaustion from unbounded response size, pagination or retries;
- vulnerable or outdated dependencies on the path used by this connector (check against `connectors-cve-triage-v3` registry notes, do not re-triage).

## 3. Verify, then report

The subagent's output is a list of claims, not findings. Check each one yourself by reading the cited code and, where it is safe, reproducing it with the local runtime and a mock endpoint on localhost. Drop what you cannot confirm; keep plausible but unconfirmed ones as `low` marked "unverified".

Never test against third-party services with payloads meant to exploit them. Never print secret values.

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in the finding format of `connector-quality-check`: `- 🔴|🟠|🟡 **<title>**: <one sentence> (`file:line`)` then an indented `Fix:` line. At most two lines per finding, no references to scratchpad or BPMN files, no request ids or test data. 🔴 = high, 🟠 = medium, 🟡 = low. Name the exploit input in the sentence. High = confirmed and reachable from user input or a secret leak. Anything that looks like a real vulnerability in released versions goes to the security process, not into a public issue: say so in the report.
