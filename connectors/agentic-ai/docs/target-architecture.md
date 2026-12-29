# Target architecture

This document shows the target state of the agentic AI module. The reference docs show the current state. [ADR 017](adr/017-target-architecture.md) records the decision.

Read this document before you plan a structural change. A structural change adds a module, a collaborator, an SPI or a policy that crosses modules.

## How the code gets to the target

- New code follows the target from the start. Existing code moves in dedicated issues, or as cleanup in a class that a change already edits, as the [code design rules](implementation-rules.md#code-design) say.
- When a trait is stable, the team adds an architecture test for it and removes the prose rule.

## Traits

1. **Functional core, imperative shell.** Decisions live in immutable domain types. AI Agent decisions live in `aiagent-model`. MCP and A2A client decisions live in the client module that owns them (ADR 015). Connector functions, job workers, stores and provider adapters do only I/O. A test can check a core decision without Spring or mocks.
2. **Translate once, at the boundary.** The boundary converts element template binding records into a valid domain configuration. The binding records stay nullable, because running process instances from earlier versions do not set the new fields. The domain configuration shows the real nullability: a value is optional only when it can be absent. The core does not read binding records and does not resolve default values. Do not replace a missing value with a default that the provider does not accept. Example: a response format set to text broke the Anthropic configuration, which needs the field left out. (#5435, #9535)
3. **One owner for each policy.** One module owns each decision that crosses modules. Examples: connection settings, instance status, the blank text rule. (#9532, #9533, #9534, #9536)
4. **Interfaces only for SPIs and for two or more implementations.** Interfaces exist for the SPIs and for places where two or more implementations exist today in production code. Example: the SPI `ConversationStore` has `InProcessConversationStore`, `CamundaDocumentConversationStore` and `AwsAgentCoreConversationStore`. An adapter is an implementation that talks to an external system. It translates between the domain and that system. A shared contract test proves each adapter. A concrete bean with `@ConditionalOnMissingBean` is also an extension point: an extension developer can replace it without an interface. Example: `AgentInstanceToolMapper`. The interface invariant I3 in [`design-guidelines.md`](design-guidelines.md#architectural-invariants) is a legacy convention. Existing pairs stay. (#9539)
5. **Typed outcomes.** A step returns a sealed outcome type. The caller matches all subtypes of the outcome. The request handler of each flavor converts the outcome into the response. (#9537)
6. **The tests follow the structure.** Use pure tests for the domain. Use contract tests for adapters. Use e2e tests for wiring and engine behavior.
7. **The build enforces stable traits.** Prose rules cover only the decisions that need judgment. When a review names a problem that a build check can find, a maintainer adds the check or opens a follow-up issue.

## Module depth and extension points

[P3](implementation-rules.md#principles) and the [code design rules](implementation-rules.md#code-design) "Narrow surface, deep module" and "One owner per invariant" also apply across modules. The extension points of one concept live together: its public SPI interfaces, the beans that extension developers can replace, the classes that they can extend, and the exceptions that their contracts require. For AI Agent concepts, the contract lives in one `aiagent-api` package. The default implementation lives in one package in its owning connector, integration or provider module, respecting the module boundaries in [ADR 015](adr/015-split-agentic-ai-into-modules.md). Example to avoid: one capability puts its SPI interface in `api.tool`, the exception that the SPI requires in `chatmodel.provider`, and the bean that extension developers replace in `aiagent.agent`.

## How this document changes

An agent MAY propose a change to this document in a PR. A team member approves each change. When a plan must deviate from a trait, or this document is missing information or out of date, the agent stops and asks. It does not decide the target alone.

## Migration path

The issues under #9532 move the existing code to these traits. The dependency graph in #9532 sets the order.
