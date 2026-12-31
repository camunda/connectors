---
name: connector-quality-check-docs-currency
description: Use when checking whether a connector's documentation in the camunda-docs repo still matches the current element template and code - fields, operations, defaults, versions, screenshots, links. Reports drift only; fixing is done separately with write-camunda-docs.
---

# Connector quality check: docs are up to date

Docs live in the camunda-docs checkout under `docs/components/connectors/out-of-the-box-connectors/<connector>.md`, plus versioned copies in `versioned_docs/` for released versions. Check the unversioned page against the **main** template, and note which supported minors need the same fix.

## Procedure

1. Pull the field list, operations, auth types and template `version` from the current element template: the newest unversioned file in `element-templates/`. Use `versioned/` or `hybrid/` templates only if the docs page describes them. "Supported minors" are the `versioned_docs/` folders whose version satisfies the template's `engines.camunda` range; diff the page against each.
2. Compare with the page, field by field:
   - a field or operation in the template but not on the page; on the page but gone from the template;
   - renamed labels, changed defaults, changed required/optional status;
   - the documented template version and `Camunda 8.x` availability notes;
   - example BPMN/JSON that uses removed or renamed properties.
3. Check links resolve: internal links and anchors by file and heading, external ones with a fetch of the public URL (skip and say so if fetching is not available); also flag links to a deprecated major version of the service's SDK or API. Check that screenshots show the current Modeler properties panel; flag those whose labels differ from the template.
4. Check the page follows the conventions of the `write-camunda-docs` and `check-camunda-docs` skills (front matter, partials, headings). Read those skills for the rules; do not run them, they open PRs.
5. `git log` of the docs page versus the connector's template/code: a page untouched while the template changed since is a hint, never a finding by itself.

## Report

If nothing contradicts the template or code, the status is PASS: say in one sentence what matched and add no findings. A difference in wording that is not wrong is not a finding.

Write to the section file the `connector-quality-check` orchestrator names (or print it if run alone), in the finding format of `connector-quality-check`: `- 🔴|🟠|🟡 **<title>**: <one sentence> (`file:line`)` then an indented `Fix:` line. At most two lines per finding, no references to scratchpad or BPMN files, no request ids or test data. 🔴 = high, 🟠 = medium, 🟡 = low. One finding per drift, each with the docs file:line and the template field it contradicts. High = docs tell users something that now fails; medium = missing or stale field; low = wording, links, screenshots. To fix, hand the list to `write-camunda-docs`.
