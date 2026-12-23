---
applyTo: "connectors/agentic-ai/**,connectors-e2e-test/connectors-e2e-test-agentic-ai/**"
---

# Agentic AI implementation rules

These rules apply to `connectors/agentic-ai` and `connectors-e2e-test/connectors-e2e-test-agentic-ai`.
Follow them when you plan a change and when you write code. To review a change, follow
[`code-review.md`](code-review.md). In a review, a rule that says to ask becomes a ❓ finding.
An imperative sentence is required. "Never" forbids. "Prefer" sets a default; a deviation states its
reason in the PR.

Follow the repo-wide connectors conventions in the repo-root [`AGENTS.md`](../../../AGENTS.md) where
they do not conflict with these rules. If they conflict, these rules apply, and the PR states the
divergence. [`connectors/agentic-ai/AGENTS.md`](../AGENTS.md) links the module operating rules (test
levels, the Definition of Done, ADRs, architectural invariants).

Before you change a module, read its `README.md` and `docs/`, and the Javadoc of the types and
annotations you use. Rules stated there apply like the rules here.

`agentic-ai-docs-lint` is a development tool and deviates from some of these rules. Its
[`AGENTS.md`](../agentic-ai-docs-lint/AGENTS.md) lists the deviations. Do not flag them in a review.

## Principles

The rules below apply five principles. A rule that applies a principle ends with it, for example
`(P2)`. When no rule names a case, reason from the principle and cite it. When a rule and a
principle conflict, follow the principle and report a 💭 that names the rule.

- **P1. A reader predicts the behavior from the name.**
  - Why: a reviewer reads the call sites more often than the bodies, so a name that hides a decision
    hides a defect.
  - Test: cover the body. From the name, the parameter types and the return type, write down what the
    method does with each input. If the body does more, or something different, the name fails.
- **P2. Each piece of logic has one home. The home hides its operations.**
  - Why: a copy of an operation drifts from the original, and a caller that must order the operations
    can order them wrongly.
  - Test: for each rule that the change adds, count the functions that implement it. The answer is
    one. A caller can use the home without knowing the order of its internal operations.
- **P3. A typical next change touches few files, and the compiler finds each one.**
  - Why: a change that must edit many files, each repeating the same rule, misses one of them sooner
    or later.
  - Test: name the typical next change (a new input source, a new provider, a new content type, a
    change of a public format or a provider API format) and count the production files that it
    edits. Do not count sealed `switch` arms that handle the new subtype, because the compiler finds
    them. Arms that can only reject it are a design smell (see *A new sealed subtype is one that most
    `switch` sites handle*).
- **P4. Each test protects one behavior that a plausible change can break.**
  - Why: a test without a purpose costs review and refactor time and finds nothing, and a test that
    mirrors the implementation breaks on every refactor and lets a behavior change pass.
  - Test: name a plausible production regression that this test detects, and that the test of the
    slice that owns the behavior does not already detect. Overlap alone does not make an existing
    test redundant. The test rules
    are in [acceptance-testing.md](acceptance-testing.md#test-topology).
- **P5. Each concept earns its place.**
  - Why: each type, interface, bean, option, module, test class and test fixture is one more thing
    that a reader must learn and that a change must keep correct.
  - Test: for each concept that the change adds, name the requirement or the rule that needs it. Then
    name what breaks when its code moves into the class that already holds the responsibility. When
    nothing breaks, remove the concept.

## Before you plan

A change in this module often has more than one location to change. Before you plan, find each
location that the change must reach:

- **Both flavors:** the AI Agent Task and the AI Agent Sub-process.
- **All element template versions** that expose the capability: v1 and v2. A deprecated version gets
  only bug fixes and security patches, no new capabilities. Example: the v1 (legacy) AI Agent element
  templates.
- **All conversation stores:** in-process, Camunda document and AWS AgentCore.
- **All providers** that the change applies to: the native providers, and the LangChain4j bridge converters when the
  change alters the domain message or content model. `LangChain4JBridgeTest` covers the bridge.
- **Running process instances:** instances that started on an earlier connector version, and process
  instance migration. See [domain rule 1](#domain-rules).
- **Backport targets:** the branches that the change goes to by backport. See [Backports](#backports).

The plan or the PR description names each location that the requirement reaches. It lists the other
locations as not affected in one line, with a reason only where it is not obvious. Do not extend the
change to an unaffected location for symmetry.

**State the change footprint.** For each concept that the change adds, the plan or the PR description
lists its production files. It names the typical next change and the files that this change will
touch. (P3)

## Simplicity first

Choose the smallest change that meets the issue or the request, follows the
[architectural invariants](design-guidelines.md#architectural-invariants) and does not move away from the
[target architecture](target-architecture.md). Keep compatibility. Add the tests that the
[testing rules](acceptance-testing.md) require, and no more. Simplicity means fewer concepts,
dependencies and decisions for callers. Line count alone does not measure it. (P5)

The existing owner is the class that already holds the responsibility.

- Add no capability that the issue or the request does not ask for. Write nothing speculative.
- Start with the existing owner and check for reusable code. Keep one-use logic inline when it reads
  clearly.
- Add a helper, type or boundary only when it hides a decision, isolates I/O, or expresses a contract
  that the change needs. For a new boundary or extension point, the plan or the PR description names
  the requirement and why the existing owner cannot meet it. (P5)
- Leave optional variants, configuration and future extension points out unless the issue or the
  request needs them.
- When the issue or the request asks for more than the user goal needs, say so at design time.
  Propose a lighter way to reach the goal and ask before you build the heavier one. (P5)
- Add no error handling for a value that the types or input validation already exclude. Example: in
  `@NullMarked` code, write no `if (message == null)` check for a parameter without `@Nullable`.

## Surgical changes

Change only what the issue or the request needs. Clean up only your own changes and the classes that
the change already edits.

- A cleanup is a fix that the issue or the request does not need: a fix of the Javadoc, the comments,
  or code that breaks the rules in this document. A cleanup is optional. Make it only in a class that
  the change already edits. A code fix needs tests that cover the changed lines and pass before and
  after the fix. It keeps the behavior and the public signatures. Put the cleanup in a separate
  commit.
- A PR whose change lands on a `stable/*` branch can include a cleanup of Javadoc and comments, but no
  cleanup of code. This applies to a PR against a `stable/*` branch, and to a PR against `main` that
  has a [backport target](#backports), because the backport applies the whole PR to each target. The
  backport PR itself adds no cleanup.
- Do not improve code, comments or formatting in other classes. A small correction (a typo, a stale
  name, a wrong sentence) in a file that the change already edits is allowed.
- Do not refactor code that works. Ask the user before each refactor, also a small one. Only a cleanup
  that adds a type, moves a method to another class or changes a public signature is a refactor.
- Tell about dead code that is not related to your change. Do not remove it unless you get a request.
- Remove the variables and functions that your change made unused.
- When the change leaves related code redundant or inconsistent, name it in the plan or the PR description
  with the risk of keeping it and the risk of changing it, and ask the user.

## Backports

A backport target is a branch that a PR against `main` goes to by backport: each `stable/*` branch
that the plan, the issue or the PR description names, and the branch of each label that starts with
`backport`, for example `backport stable/8.10` or `backport release-8.10.1`. Decide the `stable/*`
targets in the plan, before the first push, and name them in the plan and in the PR description. The
rules for a backported PR apply as soon as the PR has a target, also before it has the label: the
change is [compatible with each target](#domain-rules), and its cleanup is limited by
[Surgical changes](#surgical-changes). Add a `backport stable/X.Y` label for each `stable/*` target.

- A `stable/X.Y` branch is unreleased from its cut until the X.Y.0 release. The latest released
  `stable/*` branch is the [baseline](#domain-rules) for a change on `main`. A backported change is
  also checked against each backport target.
- Target only a `stable/*` branch that has the behavior that the fix corrects. A fix to something that
  `main` added since the baseline targets only an unreleased `stable/*` branch that has it.
- Of these branches, target the latest released `stable/*` branch, and the unreleased one when it
  exists. Add an older branch only when the issue or the user asks for it. This module exists on
  `stable/8.8` and later.
- A feature targets an unreleased `stable/*` branch only when it must ship in its X.Y.0 release. A
  feature for a released `stable/*` branch is an exception: add it only when the issue or the user asks
  for it, and backport it with the label like any other change.
- A test, CI or refactor change targets the branches of the backported change that needs it to apply
  or to pass. Otherwise, refactors, tests and CI changes have no backport target.
- Dependency updates have no backport target. Renovate opens its own PRs for each `stable/*` branch.
- Add the label before the merge. After the merge, add the label and comment `/backport`. The
  backport action (`korthout/backport-action`) then opens a backport PR for each label. For
  `backport release-X.Y.Z` labels, see the [PR template](../../../.github/PULL_REQUEST_TEMPLATE.md).
- A backport PR contains only the change from `main`, and what the resolution of a cherry-pick
  conflict needs. It has no cleanup or other change of its own. The AI review bot does not review
  backport PRs, because they apply changes that were reviewed on `main`.
- When the cherry-pick conflicts, the backport action opens the backport PR as a draft. Resolve it with
  the `fix-backports` skill. When the fix needs a different approach on a branch, open a separate PR
  against that `stable/*` branch and add no label for that branch.

## Names

The name predicts the behavior. The Javadoc states the contract: the inputs, the exceptions and the side
effects. A good name does not replace a Javadoc that the rules below require.

- **Same name, same behavior.** Overloads of one name do the same thing for different input types.
  When two factories or methods compute different things, give them different names. (P1)
- **Name the outcome.** The name of a new method states the result or the decision that the caller
  gets. Do not give a new method that makes a decision a generic verb such as `handle`, `process` or
  `do`. Existing names keep their name. Example: `AgentConfiguration.withToolDefinitions` returns the
  configuration with these tool definitions. (P1)
- **One level of abstraction per method.** A method either calls named operations in order, or does
  one operation. Do not mix calls to domain methods with field-level construction and loops. (P1)
- **A test name states the scenario and the expected outcome.** Example:
  `CompositionResultTest.readyRejectsToolCallsTogetherWithAUserPrompt`. (P1)

## Code comments and Javadoc

- Write a comment only when it makes a contract or a constraint clear that the code does not show.
  Do not describe what the code does. When a comment names what the next lines do, extract a method
  with that name, or delete the comment. (P1)
- A Javadoc states the contract of its own code as input and output behavior: what the method returns
  for which input, the requirements for its parameters, each exception and the input that causes it,
  each side effect that a caller can see, and the exact triggers that a caller can see. Link to a type
  in the same package when it helps. Example: `handleNoInput` links to `CompositionResult.NoInput`.
- Do not use the internals or the decision history of a different package or module to justify a
  precondition. When a reader must read a caller across that boundary to understand a precondition,
  document the coupling in an ADR or a reference doc, not in the Javadoc.
- A Javadoc does not name the callers or the consumers of its code, or where other code stores or
  uses the result. Examples: "used by", "shared by", "called after", "the AWS AgentCore blob".
  Callers change without a change to the contract. A class of one provider can name its own provider.
- As an exception to the rule above, the Javadoc of an extension point (an SPI in `aiagent-api` or a
  bean that extension developers can replace) can state when the agent calls a method, for which
  agent instances, and in which order relative to the other methods of the same extension point. An
  implementation must follow these triggers, so they are part of the contract.
- As a further exception to the rule on callers and consumers, a Javadoc can name the situation that
  the code serves, the BPMN behavior that it enables, facts of an external API as examples, a sibling
  type that it must stay aligned with, and the earlier connector version whose stored data the code
  reads. Examples: "so that a BPMN error boundary event can read it", "for example Anthropic's
  `pause_turn`", "state written by Camunda 8.9".
- When a claim holds only on some paths, state the contract that holds on all paths, for example
  "any value", instead of a list of the paths. This does not remove the exceptions: name each
  exception and the input that causes it.
- A Javadoc describes the code as it is. It does not tell about a change or an intent. Do not write
  a sentence that tells about a change, for example with "now", "no longer", "the new behavior",
  "previously", "replaces", "after this change", "for the time being" or "until". Judge the sentence,
  not the word. Do not name a PR, an issue, a stacked PR or future work. Put the history in
  the commit message, the PR, an ADR or [`docs/breaking-changes.md`](breaking-changes.md).
- Each claim in a Javadoc must be true for the code of the same commit, on each path, also for a job
  that runs again. Example: a job that runs again creates new message IDs, so a Javadoc must not claim
  that it computes the same result. A claim that the code does not enforce is a defect. Fix the claim,
  and add code that enforces it only when the failure is reachable. Prefer stating what the code does
  over "always" and "never".
- A commit that changes the behavior or the signature of a method updates, in the same commit, all
  affected Javadoc (including the method and its class) and current-state reference documentation that
  names the method. This also applies to a later commit in the same PR. Merged ADRs and historical
  migration entries retain their historical descriptions.
- In a review, flag a Javadoc or comment that tells about a change, that breaks the rule on callers
  and consumers with its exceptions above, that claims behavior that the code does not have, or that
  does not agree with the code or the docs.

## Domain rules

Each rule gives a principle, the location in this module where it applies, and the review finding
that caused it.

1. **Changes are compatible with running processes.** A process that runs on the baseline must
   continue to deploy and run after the change. A new field or capability must not change behavior
   when nobody sets it. The baseline:
   - On `main`: the latest minor release, for example 8.10 while `main` develops 8.11. What is new on
     `main` since then, including alpha releases, may still change.
   - On a backport: each [backport target](#backports) of the fix. A process on 8.10 keeps its
     behavior after the backport to `stable/8.10`, unless that behavior is the bug the fix corrects.

   A breaking change breaks something that the baseline has. What `main` added since the baseline, also in an alpha
   release, is not in the baseline: a change to it is not a breaking change and needs no entry in
   [`docs/breaking-changes.md`](breaking-changes.md). Look for the type, property, error code or format by name on the
   baseline branch, not by path: the module layout of `main` can differ from the baseline.

   In this module:
   - A new element template field is optional. It has no default value, or a default value that keeps
     the current behavior. This also applies to a field in a new optional object.
     (#5904, #7765)
   - Call an SDK overload that adds a field only when the field has a value.
   - A changed default value in a template is a behavior change for process developers who deploy
     with that template. A changed placeholder value is not a behavior change. Deployed process
     instances keep the value they have. Keep the old default in the template versions whose process
     developers expect it, and state the change in the PR. Example: v1 keeps the old default system
     prompt through a per-template override. (#9036)
   - A new template version may change a default for newly placed elements. Its migration recipe
     keeps the old value when process developers update an element, an absent value keeps the old
     behavior at runtime, and the PR states the change.
   - Do not deprecate a template version that process developers must update from. Web Modeler shows
     no Update action for a deprecated template. (#8896)
   - Read the state that an earlier connector version stored. Example: messages without an ID load,
     and `AgentContextSchemaMigration` migrates older stored agent contexts. (#8318)
   - Keep the agent state through a process instance migration. Example: the agent kept its
     `agentInstanceKey` only after the fix in #9164.
   - Treat text that process developers or operators see, and persisted state, as a public format.
     Examples: the text of the agent instance history, the format of a timestamp, the JSON of a
     document handle. Gate a change of it on an agent instance feature, or record it in
     [`docs/breaking-changes.md`](breaking-changes.md). A format that the baseline does not have may
     change without either. (#9631)
   - Why: a running process instance continues on the new connector version without a redeployment.
2. **Check the source before you use provider-specific data.** Data is valid only in the system that
   made it. An ID keeps its meaning.
   - In this module: when you write content that only one provider can use, tag it with that provider.
     Examples: `ReasoningContent` and `ProviderContent` have a `provider` field.
   - A provider converter must compare the tag, and must drop reasoning, provider-native content and
     IDs from a different provider. Use `AnthropicContentConverter` as the example.
   - Map a protocol ID only to the field with the same meaning. Example: use the output item ID, not
     the response ID.
   - Why: a conversation can change to a different provider. The target provider rejects data from a
     different provider or data in the wrong field. (#8343, #8272, #8279)
3. **Parse structured values. Do not join them as strings.**
   - Parse the URL and build the result with the URI API. Do not use string joins or suffix checks on
     the URL text.
   - In this module: normalize custom endpoint URLs this way.
   - Write a test for each case: trailing slashes, an existing suffix, a query and a fragment.
   - Why: string joins made incorrect paths. (#8393)
4. **Each implementation of an extension point fulfills the full contract, or fails with a clear
   error.**
   - In this module: a new provider sends the configured response format (JSON or JSON schema) to the
     model.
   - A new provider converts each content block: text, image and document.
   - If the provider does not support a part of the contract, it throws an error that names the
     unsupported value. A test covers the error. Examples: `GeminiContentConverter` for an unsupported
     document type, `BedrockConverseRequestConverter` for unsupported content in a system message.
   - The help text of a new provider shows the value format that the runtime accepts.
   - When a change stops calling a method of an extension point for some agent instances, the same
     change updates the Javadoc of the method or deprecates the method. (#9631)
   - Why: a missing part fails at runtime without an error. (#7129)
5. **Claim only the guarantees that the other system enforces.**
   - In this module: send the job key and the job lease token on every agent instance command. The
     engine rejects a command without them.
   - The engine rejects a stale lease only on create. On update, it accepts the command and skips the
     status change.
   - Do not document fencing that the engine does not do.
   - In a review, flag a Javadoc, comment or document that claims a guarantee (fencing, ordering,
     idempotency) that the other system does not enforce.
   - Why: older docs claimed fencing that the engine did not do. (#8342)
6. **Tests pin the outcome they are about.** Prefer assertions that cover the complete result of the
   behavior under test over a few of its fields. Choose the scope per test: a test of one detail may
   assert only that detail. This rule applies to all test code, including the e2e module.
   - Prefer equality assertions (`isEqualTo`, `containsExactly`) to `contains`. Compare JSON with
     `JSONAssert` in strict mode. Example: `CamundaDocumentConversationStoreTest`.
   - When code calls an external system in a loop or a retry, assert the exact number of calls. In an
     agentic loop test, assert the number of model requests, for example `modelCallCount()`.
   - In a review, flag a change that removes or weakens an assertion without a reason in the PR.
   - Why: a partial assertion lets a regression pass. A schema regression and an extra loop iteration
     passed this way. (#7463, #6999) (P4)

## Code design

Make new code agree with the [target architecture](target-architecture.md). These rules are not from
past findings. They and the target apply to new code. Existing code moves to them in dedicated issues,
or as cleanup in a class that a change already edits, by the rules of
[Surgical changes](#surgical-changes).

Write code in a functional style. A function gets its inputs as arguments and gives its result as the
return value. Values are immutable. A sealed type shows each possible outcome, so the caller must
handle each one. Side effects (I/O, Spring, the engine) stay in the services that do I/O. The rules
below make this style specific. A step is a named collaborator that an orchestrator calls in order,
for example `AgentInitializer` in `BaseAgentRequestHandler`.

- **Rich domain models.** Put behavior on the type that owns the data. Example: `AgentConversation`.
  A service is a class without domain state: a handler, composer, converter, registry, store or
  client. Add a service only for I/O, for orchestration across domain types, or for an SPI. (P2)
- **Tell, don't ask.** Do not read getters and make the decision outside the model. Call a domain
  method. The method returns the new state as a new instance. Example:
  instead of reading `AgentConversation#currentTurn` and `AgentConversationTurn#assistantMessage` in
  the handler and completing the turn there, call `AgentConversation#ingest`. It checks that the turn
  is pending. (P2)
- **Immutable by default.** Use records for values. When a record does not fit, use a final class
  without side effects. Example: the canonical constructor is too large, and the type needs named
  factory methods such as `of`, `fromFoo` or `fromBar`. A change makes a new instance.
- **No side effects on arguments.** A public or package-private method returns a new value. It does
  not change its arguments. A private method can add items to a local accumulator. Example: do not
  write `void addToolCalls(List<ToolCall> target, ...)` that adds items to the list from the caller.
  Write `List<ToolCall> toolCalls(...)` that returns a new list.
- **Sealed and exhaustive.** Make a closed hierarchy `sealed`. When the handling differs per subtype,
  match it with a pattern `switch` without `default`, so a new subtype causes a compile error where it
  is not handled. When only one subtype needs special handling, use `instanceof` or a `switch` with
  `default`. Example: `AgentInitializationResult` and its
  `switch` in `BaseAgentRequestHandler.handleRequest`. (P3)
- **A new sealed subtype is one that most `switch` sites handle.** Before you add a subtype to a sealed type that
  many locations match, count the arms that can only throw. When most of them throw, carry the value
  in a narrower type. Sealed types stay the default. The question is whether a value that most
  consumers reject belongs in the hierarchy. (P3)
- **Outcomes as types.** When a step has more than one expected outcome, return a sealed outcome type.
  Do not use a flag, `null` or an exception for an expected outcome. Use an exception only for an
  error. Example: `CompositionResult` with `Ready`, `NoInput` and `Deferred`.
- **Null-marked code.** All code is `@NullMarked`. Mark each value that can be absent with `@Nullable`.
  See [Null safety in `connectors/agentic-ai/AGENTS.md`](../AGENTS.md#null-safety).
- **`Optional` only as a return type.** Use `@Nullable` for fields and parameters.
- **Generated builders, not long constructors.** For a record with many components, use
  `@AgenticAiRecord` and its generated builder. Example: `AgentMetrics`.
- **No new utility classes.** Put a function on the type that it is about, or on a named domain concept.
  Example: `DocumentMimeTypes`. Do not add `*Util` or `*Utils` classes.
- **Wire the main collaborators with dependency injection.** Make each service a Spring bean with
  `@ConditionalOnMissingBean`, also when it has no interface. An extension developer can then
  replace it with a bean of their own. Do not make such a bean class or its public methods `final`,
  so an extension developer can also extend it. Example: `aiAgentInstanceToolMapper` for
  `AgentInstanceToolMapper`. Create a small helper with `new` inside its owner. When a bean is a
  good candidate for a public interface (for example an SPI that extension developers can
  implement), say so in the plan or the PR description. The team decides about the interface.
- **One reason to change per class.** A small change to a responsibility that an orchestrator already
  has stays in the orchestrator. When the orchestrator gets a new decision or new I/O, move it into a
  named step. Do not add it as one more method of the orchestrator. Example: `BaseAgentRequestHandler`
  calls `AgentInitializer` and `AgentConversationTurnInputComposer` as steps.
  Do not add a class that only forwards to another class. A framework entry point, such as a
  connector function that hands the job to its handler, is exempt. (P3)
- **Narrow surface, deep module.** Keep the public types and the extension points of one concept in
  one package per module. Make a type or a member public only when code in a different package calls
  it, or when code of an extension developer extends or replaces it. Do not add a public member that
  only tests call. A public method of a domain type does the whole job that its name promises. The
  caller does not call a precondition method first. Depth is the work that a type hides per public
  method. This rule never requires a new interface. (P2)
- **One owner per invariant.** When a rule must be true on more than one entry path, one function
  enforces it. Example: when each input that enters the conversation must be validated, the user
  prompt, event and tool result paths call the same validation function. A caller
  does not call the operations in sequence, and does not choose between two implementations of the
  same operation. (P2)
  - A change that adds such a rule adds one function and one call to it per path.
  - Do not add a second copy of a sequence of domain operations. Put the sequence on the domain type that
    owns the data, as "Rich domain models" says, and call it from each path. The home is never a
    helper class.
  - An owner exists only when two callers need it now (see [Simplicity first](#simplicity-first)).
  - When the only way to avoid a copy is to refactor existing code, name it in the plan or the PR
    description and ask the user, as [Surgical changes](#surgical-changes) says.
- **Decide a mode once per step.** Resolve a per-instance mode, such as the document handling that an
  agent instance feature selects, once per step at the class that owns the decision, into a value or a
  strategy. The rest of the step uses that value or strategy and does not decide the mode again. (P2)
- **A required guard has one shared test.** When a domain rule requires the same guard in each
  adapter, one test runs each adapter against the guard. A change that adds an adapter adds it to
  that test. When the test does not exist yet, the change adds it. Example of such a guard: the
  provider tag comparison that [domain rule 2](#domain-rules) requires in each converter. (P2)
- **Exceptions belong to their contract.** When a Javadoc in `aiagent-api` requires an exception, the
  exception class is in `aiagent-api`.
- **Native providers and LangChain4j share no integration code.** A native SDK provider and the
  LangChain4j integration do not share helpers or exception types of one integration. Code that every
  provider needs, such as the content types all providers accept or an exception every content
  converter throws, lives in `chatmodel.provider`. Why: the two integrations change
  independently, and a shared helper couples them.
- **Member order.** Order the members of a class as constants, fields, constructors, then methods.
  Prefer nested types at the end. Put them at the top when the class reads better that way, and
  between methods only when that is the best place. Why: a reader sees the state of a class before
  its behavior.
- **Consistent parameter order.** Related methods, such as the methods of one type or the overloads
  of one method, take the parameters they share in the same order. A method that takes both the
  execution context and the agent context takes them in this order: `AgentExecutionContext`, then
  `AgentContext`. Why: a caller can rely on the order without reading each signature.
- **Code agrees with the accepted ADRs.** When code diverges from an accepted ADR, the same change
  supersedes or extends the ADR with a new ADR, as the [ADR authoring rules](adr/README.md) say.

For interfaces, follow trait 4 of the [target architecture](target-architecture.md) (#9539).
