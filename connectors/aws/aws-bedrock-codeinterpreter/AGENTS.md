# AWS Bedrock AgentCore Code Interpreter: Agent Instructions

The `connector-aws-bedrock-codeinterpreter` module is the Camunda outbound connector for the AWS Bedrock AgentCore
Code Interpreter. It runs code in an AWS sandbox. The template versions 1 to 3 run code one time: the connector
creates a session, runs the code and stops the session in one job. A sandbox mode that keeps files and state across
calls is added in steps.

The module does not depend on the Agentic AI modules. The two sides agree on a protocol document, not on code:

- [ADR 024, sandbox protocol and lifecycle](../../agentic-ai/docs/adr/024-sandbox-protocol-and-lifecycle.md): the
  decision and the reasons.
- [Sandbox protocol page](../../agentic-ai/docs/architecture/sandbox-protocol.md): the contract (`exec`, `terminate`,
  error codes, limits) and the measured AgentCore behavior.

A change to the sandbox mode follows both documents. Do not copy their content here or into code comments. When a
change must differ from them, update them in the same change or ask first.

Repo-wide conventions (build, commits, pull requests, CI, spotless, license headers, element template checks) are in
the repo-root [`AGENTS.md`](../../../AGENTS.md). They are not repeated here.

> Edit `AGENTS.md`; `CLAUDE.md` only imports it.

## Documentation

- Before you plan or implement a change: [Implementation rules](docs/implementation-rules.md) (approach, code design,
  null safety, ErrorProne) and [Architecture](docs/architecture.md) (package layout, architecture tests).
- Before you write or change tests: [Testing](docs/testing.md).
- Before you touch a connector annotation or a template: [Element templates](docs/element-templates.md).
- Before you write a document, a Javadoc or a comment: [Documentation rules](docs/documentation-rules.md).
- To review a change, or to decide whether a human must approve it: [Code review](docs/code-review.md).

## Gotchas

- The template versions 1 to 3 keep their behavior. See [Element templates](docs/element-templates.md).
- Never edit template JSON by hand. See [Element templates](docs/element-templates.md).
- `oneshot` is frozen. See [Package layout](docs/architecture.md#package-layout).
- The module never depends on the Agentic AI modules. See [Architecture tests](docs/architecture.md#architecture-tests).
- `AgentCoreSandboxBehaviorTest` costs money. See [The AgentCore behavior test](docs/testing.md#the-agentcore-behavior-test).

## Build and test

Run the commands from the repository root.

```bash
./mvnw -pl connectors/aws/aws-bedrock-codeinterpreter clean install   # build, tests, spotless, license check, dependency analysis
./mvnw -pl connectors/aws/aws-bedrock-codeinterpreter test            # tests only
./mvnw -pl connectors/aws/aws-bedrock-codeinterpreter test -Dtest=CodeInterpreterArchTest
```

If `-pl` alone fails on stale snapshots of the modules this one depends on, add `-am`. Run
`./mvnw spotless:apply -pl connectors/aws/aws-bedrock-codeinterpreter` and `./mvnw license:format` when you skip
`install`; the pre-commit hooks enforce both.

## Definition of done

- [ ] The module builds with `./mvnw -pl connectors/aws/aws-bedrock-codeinterpreter clean install`.
- [ ] Tests for the change are added or updated and pass. The e2e decision is made: a test, a stated reason or a
      question. See [Testing](docs/testing.md).
- [ ] The change follows [How to approach a change](docs/implementation-rules.md#how-to-approach-a-change) and
      [Code design](docs/implementation-rules.md#code-design).
- [ ] Element templates regenerate with no unexpected diff, and no file in `versioned/` changed. See
      [Element templates](docs/element-templates.md).
- [ ] The architecture test passes without a new exception. See [Architecture tests](docs/architecture.md#architecture-tests).
- [ ] A change to the sandbox mode matches ADR 024 and the protocol page.
- [ ] Each Javadoc and document that names a changed method agrees with the code at the last commit. See
      [Documentation rules](docs/documentation-rules.md).
- [ ] New decisions (persisted state, names, defaults, limits) and their reasons are in the PR description.
