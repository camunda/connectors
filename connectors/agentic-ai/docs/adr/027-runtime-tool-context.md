# The context of a runtime tool

* Deciders: Agentic AI Team
* Date: Dec 11, 2026

## Status

**Accepted**. Extends [ADR 016](016-runtime-tools.md) and closes its follow-up "No access to stored messages".

## Context and Problem Statement

[ADR 016](016-runtime-tools.md) gave a runtime tool the execution context and the agent context. Both are records of the
data model, and through them a tool could read the stored messages of the conversation. A tool has no use for the
conversation, and the persisted shape of a record cannot be a contract that grows without breaking tools. A tool still
needs to know the process and the tenant it runs in, and to create documents in the document store of that tenant.

## Decision Drivers

* **Tools are extensions**: custom runtime tools are written outside the module, and the conversation is not an API
  that we offer them.
* **A growing SPI**: the SPI is experimental and gains members after 8.11, which must not break tools.
* **Tools run in a process**: a tool can depend on the process, the element, the tenant or the variables of its job.
* **The agent changes between rounds**: the documents that a round of calls returned are registered before the next
  round.

## Considered Options

1. Hand the tool a copy of both contexts with the conversation set to `null`.
2. A context type of the SPI with flat members.
3. Keep the contexts and document that a tool must not read the conversation.

## Decision Outcome

Chosen option: **Option 2, a context type of the SPI**. It is the only option that closes the access through the agent
context and does not bind the SPI to the persisted shape. Option 1 still binds the SPI to both records, and option 3
leaves the access open.

### D1: What the context holds

The job context of the connector SDK, the key of the agent instance, the features of the instance, the document with an
id, and the document factory of the job. A tool creates a document with the factory in the store of the physical tenant
of the job, which a factory injected into a bean cannot do.

### D2: The job context stays whole

The job context stays whole, with its variables and custom headers: like a connector, a tool can depend on the
process, the element, the tenant or a variable of its job. The variables are the job input and include the persisted
state of the agent. The conversation in them has no supported shape: the Javadoc places it outside the contract.

### D3: No configuration and no other agent state

The configuration, the properties, the metrics and the other persisted state of the agent are not part of the context.
A narrow member is added when a tool needs one; it does not break tools.

### D4: One context per call site

The tools are offered with the agent as it is at the start of the job, and each round of local tool calls is executed
with the agent of that round, so the documents that an earlier round returned are known.

### D5: The features are the one gate

A tool reads a feature of the agent instance with `supports(String)`, such as `supports(AgentFeatures.DOCUMENTS)` for a
tool that takes or returns documents. The context has no shorthand for one feature: `tracksDocuments()` is removed from
the context and from `AgentContext`, which amends [ADR 021](021-document-handling-per-agent-instance.md). Gates of
other kinds can be added to the context later and are read the same way.

The harness decides whether the agent offers runtime tools at all, with the `runtimeTools` feature, before it asks a
tool. `RuntimeTool#isEnabled` decides for one tool, such as by a feature or by the process definition of the job.

## Consequences

* A tool cannot read the stored messages through a typed member of the context. With the in-process conversation
  store, the variables of the job context still hold them, in a shape that is not part of the contract (D2).
* A tool that read the agent context or the execution context has no replacement until a narrow member is added. The SPI
  is new in 8.11 and experimental, so no released version has the old context.
