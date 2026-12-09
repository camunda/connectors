# Testing

This page covers the test levels, the test rules and the AgentCore behavior test.

Choose the test level before you write code. Prefer a test that fails before the fix or the behavior exists.

- **Unit tests run in-process.** They open no socket and start no server or container. Replace the AWS SDK client with
  a fake or a mock at the edge of the slice. `CodeInterpreterExecutorTest` is the model.
- **Test a slice through its entry point.** Build the classes inside the slice for real and replace only the I/O
  collaborators. A refactor inside the slice then needs no change to the tests.
- **Assert outcomes.** Assert the returned value or the complete result, not a few fields. Use `isEqualTo` or
  `containsExactly` and not `contains`. Use `verify` only for calls to AWS, and assert the exact number of calls where
  a loop or a retry makes it matter. A change that removes or weakens an assertion states the reason in the PR.
- **A test has a purpose.** Name the plausible regression it detects. Do not assert that an accessor returns its
  constructor argument.
- **Simple test code.** Arrange, act, assert. No loop, no condition and no computed expected value in a test: write
  the expected value as a literal and use a parameterized test for variants. A factory call with literal arguments,
  such as `Duration.ofSeconds(90)`, counts as a literal. Do not convert units or derive the expected value from the
  input. Keep the data of one test class in that class. Add a shared fixture only when two test classes use it, and
  reuse `BaseTest`.
- **Mock only I/O collaborators.** Build records and domain types for real.
- **E2E decision.** An e2e test is for behavior that a process developer or operator sees through BPMN, element
  templates, process variables or incidents, and that depends on the engine. Test everything else without a cluster.
  If a change alters such behavior and adds no e2e test, state the reason in the PR. If you cannot tell which level a
  change needs, ask before you write code.
- **Real AWS.** A unit test cannot show what AgentCore does. `AgentCoreSandboxBehaviorTest` runs against the real
  service and pins one fact of the protocol page per test. Do not report a mocked run as a real-service result, and
  state in the PR what remains unverified.

## The AgentCore behavior test

`AgentCoreSandboxBehaviorTest` starts paid AWS sessions. It is skipped unless `AGENTCORE_MEASUREMENT_REGION` names a
region, and the AWS default credentials chain supplies the credentials. Run it on purpose and only when a change
needs it, for example when the SDK version changes or the protocol page needs a review:

```bash
AGENTCORE_MEASUREMENT_REGION=us-east-1 ./mvnw test \
  -pl connectors/aws/aws-bedrock-codeinterpreter -Dtest=AgentCoreSandboxBehaviorTest
```

A failing test means AWS or the SDK changed. Review the protocol page before you change the test.
