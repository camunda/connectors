# Acceptance testing through public interfaces

Test use cases and observable behavior, not per-class coverage gaps. Prefer: before you fix a bug,
write a test that fails because of it. Before you add behavior, write a test that states it. When
the test cannot compile before the change, say so in the PR.

Accept a complete user-facing capability with an e2e test through the interfaces that process
developers and operators use. Use CPT with BPMN, templates and process variables, or the exposed
API. Assert the results that process developers and operators see, including required observability.
For integration-dependent behavior, follow the [integration-target rules](#integration-targets).
Each test asserts the outcome it is about
([domain rule 6](implementation-rules.md#domain-rules)).

## Choosing e2e vs unit tests (mandatory decision)

Choose the test level before you implement each code change. An e2e test is only for user-facing
behavior: a result that a process developer or operator sees through BPMN, element templates,
process variables, incidents or the exposed API, and whose correctness depends on the engine and
BPMN wiring. Test all other behavior without a cluster. If you add no e2e test for a change in the
E2E-required list below, state the reason in the PR. In a stack of PRs, the reason can name the later
PR that adds the e2e test. If you cannot tell which test level the change needs, ask the user before
you write code. The examples below are illustrative, not exhaustive.

- **E2E test required** when the change alters user-facing behavior on the distributed / BPMN contract:
    - job completion semantics or ad-hoc sub-process directives
    - element activation from tool calls
    - variable flow to/from Zeebe (`toolCallResults`, `agentContext`, `toolCall`, `toolCallResult`)
    - conversation memory persistence across job boundaries
    - event handling (interrupt / wait behaviors)
    - the full request → LLM → response cycle
    - element-template behavior
- **Tests without a cluster are sufficient** when correctness is provable without the engine:
    - prompt composition, schema generation, content/tool conversion
    - response formatting, error messages, pure transformations
    - provider request and response mapping
    - a refactor that does not change user-facing behavior
- **One e2e test per user-facing scenario:** the main path, and each failure that the user sees, such
  as an incident or an error variable. Add an e2e variant (a provider, an option, a content type)
  only when it changes the BPMN wiring or the result that the user sees, or when the
  [real-provider coverage](#real-provider-coverage) requires it. Test the other variants without a
  cluster.

When the change needs an e2e test, or adds or changes one, add the `e2e-tests` label to the PR. CI
then runs all e2e modules on each push. Without the label, the e2e tests run only nightly, after the
merge.

## Unit tests

These rules apply [P4](implementation-rules.md#principles): each test protects one behavior that a
plausible change can break. Pin the outcome the test is about ([domain rule 6](implementation-rules.md#domain-rules))
in the slice that owns it (see [Test topology](#test-topology)). The test level decision above stays
mandatory.

- **A test that only reads back its input has no purpose.** Do not assert that an accessor returns its
  constructor argument. Test derived values, validation and decisions.
- **Mock only I/O collaborators.** These are SPIs, stores, clients and the engine. Build records
  and domain types for real, with their constructors or builders. Test a core decision without
  mocks. Example: `AgentConversationTest`. A build check can find a mock of a record or a domain type.
  Mock a collaborator that does no I/O only in these two cases: building it for real needs I/O or
  setup that does not belong to the behavior under test, or the test needs a failure that the real
  collaborator cannot produce. State the case in a short comment in the test.
- **Keep stubs strict.** When a test uses mocks, run it under `MockitoExtension`. Its strict stubs fail
  the test on an unused stub. Stub only what the test uses. Use `lenient()` or `Strictness.LENIENT` only
  when there is no other sensible way: an unused stub hides that the test does not check what it claims.
- **Assert outcomes. Verify only interactions with I/O collaborators.** Assert the returned value or state.
  Use `verify` and `inOrder` only for calls to an external system, where domain rule 6 needs the
  number of calls.

## Simple test code

These rules apply to all test code, including the e2e modules. A reader understands a test from the
test method alone. (P4, P5)

- **Arrange, act, assert.** The test method shows the input, the call and the expected outcome, in
  this order.
- **No logic in a test.** Write no loop, condition or computed expected value. Write the expected
  value as a literal. For variants of one behavior, use a parameterized test.
- **Keep test data in the test.** Build the data of one test class in that class. Add a shared
  fixture, builder or helper only when two or more test classes use it.
- **Group with `@Nested` by behavior.** Group the cases of a large test class by behavior, one level
  deep. Do not group by production class. A group that needs its own setup is a separate slice: move
  it into its own test class.
- **No test-only abstractions.** Add no base class, JUnit extension or custom assertion for one test
  class. Reuse the existing base classes, fixtures and assertions.

## Test topology

- **A unit test runs in-process.** It opens no socket and starts no server or container. Replace the I/O at the slice edge with an in-memory fake, for example the HTTP client
  seam of a vendor SDK. A test that uses WireMock, Testcontainers or a real network connection is an
  integration test.
- **Test a slice through its entry point.** A unit is a slice of behavior with one entry point: a
  domain type, a step, an adapter or the public types of a package. A unit is not each class. Test
  the classes inside a slice through its entry point. A test class is named after the entry point and
  lives in its package. A component test stays at its component level and tests use cases.
- **A refactor inside a slice keeps its tests green.** Build the classes inside the slice for real,
  and replace only the I/O collaborators at its edge (see *Mock only I/O collaborators*). Then an
  extracted helper or a moved method needs no change to the tests. A test that must change for such
  a refactor tests a slice that is too fine.
- **Test each behavior once, in the slice that owns it.** A component or e2e test covers the wiring
  of its level. It does not test again the branches that a slice test proves. Overlap alone does not
  make an existing test redundant (P4).
- **Test shared behavior once.** In unit and component tests, test the behavior of a base class in one
  place. A flavor test covers only what the flavor changes. A PR can delete a duplicate test when it
  names the test that keeps the coverage. E2e tests cover the AI Agent Task and the AI Agent
  Sub-process separately, because their BPMN models differ.
- **One home for shared test helpers.** Put the shared test helpers of a module into its one test
  support package, for example `testutil` in `connector-aiagent`. Do not add a second package for the
  same purpose. The e2e modules follow the package rules in the e2e
  [`AGENTS.md`](../../../connectors-e2e-test/connectors-e2e-test-agentic-ai/AGENTS.md#writing-tests).

## Test suites

Unit and component/integration tests that do not require a Camunda cluster belong in the connector
modules. Use JUnit 5, Mockito and AssertJ as appropriate; Spring context slice, autoconfiguration
and WireMock tests are also valid when they exercise the relevant behavior. A WireMock test is an
integration test (see [Test topology](#test-topology)).

E2E tests live in `connectors-e2e-test/connectors-e2e-test-agentic-ai/`: see its
[`AGENTS.md`](../../../connectors-e2e-test/connectors-e2e-test-agentic-ai/AGENTS.md) and the
[E2E runbook](../../../connectors-e2e-test/connectors-e2e-test-agentic-ai/README.md).

## Integration targets

For changes that depend on an integration, name the test target and explain what it establishes
in the PR description. A real protocol reference server can establish MCP/A2A interoperability
without LLM API keys. When behavior depends on an LLM provider, add a real-provider test if API
keys are available.

WireMock tests can establish connector behavior and BPMN wiring, but do not prove interoperability
with a real integration. When credentials or other prerequisites are unavailable, state in the PR
description what was tested and what remains unverified.
Do not report a stubbed run as a successful real-integration test.

## Real-provider coverage

Real-provider changes update the `RealProviderApiSmokeSupport` provider/capability matrix and
`RealProviderSelectionTest` where applicable. Update the corresponding `ci: true` registry row or record an
explicit manual-only decision in `requiredCiCapabilities` (see
[Real-LLM CPT coverage](../../../connectors-e2e-test/connectors-e2e-test-agentic-ai/AGENTS.md#real-llm-cpt-coverage)).
