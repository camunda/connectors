---
name: connector-quality-check-feature-gaps
description: Use when checking a connector for missing functionality that would be clearly valuable to customers - low-hanging, high-value additions such as an obvious missing operation, option or output, not nice-to-haves. Reads the connector, template and service API, runs nothing.
---

# Connector quality check: feature gaps

Reads only. Find the few additions a real customer would hit within their first projects and that are cheap to build. Quality over quantity: an empty result is fine.

## 1. Gather

- The connector's operations, inputs, outputs and options from its element template and code.
- What the underlying service's official API/SDK offers (read its docs or the SDK already on the classpath; do not guess from memory).
- Sibling connectors in this repo that solve the same problem (for example another storage or messaging connector) for features this one lacks.
- Open GitHub issues for the connector, if `gh` is available (`gh issue list --search "<connector>"`), so a gap that is already requested counts as a stronger signal and a duplicate is not reported as new.

## 2. What counts

Report a gap only if **all** hold:

- **Valuable**: customers would otherwise need a workaround such as a custom job worker, a second connector, or a FEEL/script hack. Typical examples: a missing basic operation of the same resource (list, delete, exists when create/get exist), a missing common option the service exposes (pagination, filters, timeouts, custom endpoint, retry, content type), a missing output customers always need (ids, metadata, status), support for an auth method the service's own SDK supports by default, batch where only single items work.
- **Cheap**: the service API/SDK already provides it, and it fits the existing structure with a small change (roughly one operation or field, no new architecture, no new dependency).
- **Safe**: it does not widen the attack surface in a way the security step would flag (for example arbitrary endpoints or file paths); if it does, say so in the finding.

Do not report: nice-to-haves, cosmetic options, rarely used service features, rewrites, or anything that needs a design discussion. Cap the list at five, most valuable first.

## 3. Report

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in the finding format of `connector-quality-check`: `- 🟠|🟡 **<title>**: <sentence: what is missing and why customers need it> (`file:line` of where it would go)` then an indented `Fix:` line naming the API call or SDK method to use and the rough size. Use 🟠 when customers commonly need a workaround, 🟡 otherwise; never 🔴. Mention a matching open issue number in the sentence if one exists. At most two lines per finding, no scratchpad references.
