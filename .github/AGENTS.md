# CI scripts and workflows

- Keep inline code (`run:` or `github-script`) short. It may call one tool or set an output.
- Move code that decides something into a script under `.github/scripts/`. This covers authorization, the ref to check out or publish, and which jobs run. It also covers any code whose bug would not fail the job.
- Name a test `test_*.py`, `*_test.py`, `*.test.js` or `*.test.mjs`. It must run without network or secrets.
- `workflow-scripts-test.yml` runs these tests on every change under `.github/`. Keep your tests discoverable by it.
- Change a script and its test in the same PR.
- Run `actionlint` on each workflow you change. Config: `.github/actionlint.yml`.
- Pin each external action to a full commit SHA. Add the version as a comment. Do not use a tag or a branch.
- A workflow that a PR can trigger and that has secrets or a write token loads scripts only from a trusted ref, never from the PR head. Examples: `workflow_run`, `pull_request_target`.
