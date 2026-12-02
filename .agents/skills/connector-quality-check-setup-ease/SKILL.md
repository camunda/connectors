---
name: connector-quality-check-setup-ease
description: Use when reviewing how easy a connector is to set up for a first-time user - element template fields, defaults, labels, help text (tooltips, placeholders, descriptions), required secrets, and the number of steps to a working task. Reads the element template and docs, runs nothing.
---

# Connector quality check: ease of setup

Read the element template (`connectors/**/element-templates/*.json`) and the connector's docs page as a first-time modeler who has never seen the service. Do not read the connector code to fill gaps: if a user would need to, that is a finding.

## Procedure

1. **Minimal path.** Starting from the template defaults (the operation, auth type and input source it pre-selects), list every field a user must fill to get one working call. Report that count; if a shorter route exists by changing a dropdown, report it too. Flag any required field with no hint on where to find the value.
2. **Per field, check:**
   - help text is in the right place, following the repo rule (root `AGENTS.md`, "Field hints", and `connectors/agentic-ai/docs/template-text-guidelines.md`):
     - `tooltip` (shown on hover) holds explanations and links: what to enter and where to get it, about 200 characters of prose before the link;
     - `placeholder` holds the default value, or an example if there is no default; text inputs only (not dropdowns or checkboxes), under about 40 characters;
     - `description` is always visible, so only for value constraints, `Note:`/`Warning:` markers and critical guidance, one short sentence of at most 100 characters;
   - every required field has a tooltip that says what to enter and where to get it, and a placeholder with an example or default. A tooltip that only restates the label ("Name of the bucket") is a finding. An empty `description` is correct, not a finding. Explanation text sitting in an always-visible `description` is a finding;
   - text style: addresses the user in active voice, ends with a period, uses "for example" not `e.g.`, and a docs link names its target ("See the <a href=...>documentation</a>.");
   - `feel` mode matches what users type (plain string vs expression);
   - secrets are suggested as `{{secrets.NAME}}`, not as raw values;
   - conditional fields appear only for the chosen operation/auth type, and the dropdown order puts the template's default (the common choice) first and destructive options last;
   - no two fields share a label, and a choice that is only valid in some environments (SaaS vs Self-Managed/Hybrid) is hidden or gated by a condition, not just noted in its label;
   - `resultVariable`/`resultExpression` have a tooltip with an example for the useful output fields, and optional fields that produce a surprising result when left empty say so in their tooltip;
   - field groups are in the order a user works through them.
3. **Constraints that can be validated up front** (regex, required, min/max) are in the template, not only enforced at runtime.
4. **Naming.** Terms in the template match the service's own console and docs, and match the docs page.

## Report

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in the finding format of `connector-quality-check`: `- 🔴|🟠|🟡 **<title>**: <one sentence> (`file:line`)` then an indented `Fix:` line. At most two lines per finding, no references to scratchpad or BPMN files, no request ids or test data. 🔴 = high, 🟠 = medium, 🟡 = low. Every `Fix:` about help text names the mechanism: "add a tooltip ...", "add placeholder `x`", "move to a tooltip". Never just "add a description", unless the text is a value constraint. Findings only. Put "Minimal path: N required fields" in your chat reply, not in the section. High = a user cannot work out a required value; medium = ambiguous or misleading field; low = polish.
