# Code review

This page covers how to review a change and when a human must approve it.

Review finds problems and does not fix them. Report a finding only when you can point to the code, and report only
code that the diff changes or makes wrong.

1. **Reuse.** Search for existing code with the same purpose. Report it with the `file:line`.
2. **Simplicity.** Find code that the request does not need: a speculative capability, an option nobody asked for,
   an abstraction without a requirement, an interface with one implementation, a test or helper that the testing
   rules do not need.
3. **Rules.** Check the change against the docs that [AGENTS.md](../AGENTS.md#documentation) lists. Name the rule by its doc and heading.
4. **Locations.** Check that the change reaches each place that [How to approach a change](implementation-rules.md#how-to-approach-a-change)
   lists.
5. **Build checks.** When a build check (ArchUnit, ErrorProne, NullAway, spotless) can find the problem, name it.
6. **Generated templates.** A changed template JSON needs a matching change to a generator input in the diff.
   `versioned/` is static and exempt.
7. **Decisions.** A change that decides persisted state, a name, a default or a limit states the decision and its
   reason in the PR description.

Start each finding with a code: ❌ blocking (a rule breaks or a failure is reachable), ❓ a possible problem the author
must clarify, 🔧 advisory, 🙃 nitpick, 💭 a rule discussion with nothing to change in this PR. Rate the likelihood and
the end-user severity of each ❌, ❓ and 🔧.

## Human review required

A human must approve the change when any of these applies:

1. The change reads, stores, logs or forwards a credential, a token or an API key.
2. The change affects running process instances or released element templates: persisted state, a public format, a
   variable name, a template ID, a job type, a released template or a migration recipe.
3. The change weakens or removes a rule or a build check: a new exception in the architecture test, a deleted
   architecture test, a new `@NullUnmarked` or `@SuppressWarnings`, a changed compiler option.
4. The change adds a dependency.
5. The PR description declares a deviation from a rule. The declaration never removes a finding.

The AI review config always escalates these paths: `element-templates/versioned/`, `AGENTS.md`, `CLAUDE.md`, each file
under `docs/`, the module `pom.xml` and the architecture test. Keep that list in line with this section.
