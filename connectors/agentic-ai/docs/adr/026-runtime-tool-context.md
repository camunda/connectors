# The context of a runtime tool

* Deciders: Agentic AI Team
* Date: Dec 11, 2026

## Status

**Accepted**. Extends [ADR 016](016-runtime-tools.md) and closes its follow-up "No access to stored messages".

## Context and Problem Statement

[ADR 016](016-runtime-tools.md) gives a runtime tool a read-only context. The context handed the tool the execution
context of the job and the agent context of the agent instance. Both are records of the data model, not types of the
tool SPI. The agent context is the persisted state of the agent and holds the pointer to the conversation, and with the
in-process store it holds the stored messages. The execution context holds the input of the job, with the configuration
of the agent and the agent context the job started with. A tool could therefore read the stored messages in three ways:
from the agent context, from the initial agent context of the execution context, and from the raw variables of the job.

A tool has no use for the conversation: it works on its arguments and on what the agent knows, such as its documents. The
persisted shape of a record also cannot be a contract. ADR 016 promises that the types a tool receives can grow without
breaking tools, and a record whose whole persisted shape is visible to tools cannot keep that promise.

A tool still needs to know where it runs, for example the process and the tenant of the job, and it must be able to
create a document in the document store of that tenant.

## Decision Drivers

* **No conversation for a tool**: the stored messages are not part of what a tool can read.
* **A contract of its own**: the context can gain members without breaking tools, and the persisted shape of the agent
  is not a contract.
* **Awareness of the process**: a tool knows the process, the element and the tenant it runs for.
* **Documents of the tenant**: a tool creates a document in the physical tenant of the job. A document factory that is
  injected into a bean serves one tenant only.
* **The agent as of the call**: a tool sees the documents that an earlier round of calls returned.
* **A small surface**: only what a tool needs today, with room to add narrow members.

## Considered Options

1. Hand the tool a copy of both contexts with the conversation set to `null`.
2. A context type of the SPI with flat members and a view of the documents of the agent.
3. A context type of the SPI that groups its members, for example under a member `agent()`.
4. Keep the contexts and document that a tool must not read the conversation.

## Decision Outcome

Chosen option: **Option 2, the context type of the SPI**, because it is the only option that closes the access through
the agent context and gives the SPI a contract that is independent of the persisted shape. Option 1 makes the context
look like a fresh agent, still binds the SPI to the whole shape of both records and leaves the raw variables open.
Option 3 needs a name for the group, and `agent()` is ambiguous between the agent, the agent instance and its
configuration. Option 4 leaves the access open.

### D1: What the context holds

The context holds the job context of the connector SDK, the document factory of the job, the key of the agent instance
(empty before the engine created it), whether the instance was created with a feature, whether it tracks its documents,
and a view of the documents the agent knows. The check for tracked documents stays next to the general feature check
because a tool with a document parameter or a document effect must gate on it. The key of the agent instance is not read
by a tool yet. With the job context it tells a tool where it runs, which is the reason for the context.

### D2: The raw variables of the job stay reachable (accepted escape hatch)

This is an accepted escape hatch, not an oversight. The job context is complete. It is a type of the connector SDK and it is how a tool knows the process it runs in, so a
restricted copy would remove the awareness of the process. Its raw variables are the job input, which includes the
persisted state of the agent and therefore the in-process conversation. The Javadoc says that they are not part of the
contract. The boundary of this decision is therefore a contract and not an enforcement: a tool that reads the raw
variables works outside the contract and can break in any release. Only a restricted job context in the connector SDK
closes this access.

### D3: No configuration

The configuration of the agent is not part of the context. It holds the user prompt and the configuration of the chat
model with its credentials, and its list of tool definitions is empty in the context of a tool although its Javadoc
calls the list authoritative. The per-invocation input of the job is not part of the context either. A tool that needs a
setting adds a narrow member for it, such as the memory settings, which does not break tools. Until then it reads the
setting from the raw variables, outside the contract.

### D4: Documents are a view of their own

The documents of the agent are a member of the context that returns a view with two operations: the document with an id,
restored with the document factory of the job, and the ids of the known documents in registration order. A tool that
lists the documents of an agent needs no further change of the SPI, and returns the documents of the connector SDK, which
the model reads as handles. The view is a snapshot of the agent as of the call.

### D5: The document factory of the job

The context hands the tool the document factory of the job. A tool creates a document with it in the document store of
the physical tenant of the job, and the agent registers the document when the tool returns it in its result. Creating a
document is not an operation of the view of the documents, which stays "the documents the agent knows".

### D6: One context per call site

The context is built in one place and never cached for the job. The tools are offered with the agent as it is at the
start of the job. Each round of local tool calls is executed with the agent as it is in that round, because the documents
that a runtime tool returned in an earlier round are registered between the rounds, and both the check whether a tool is
enabled and the view of the documents must see them.

### D7: What stays out

The properties of the agent, which hold the state of the gateway tool handlers, the metrics, the persisted tool
definitions, the response documents and the state of the agent are not part of the context. Each of them can be added
later as a narrow member without breaking tools.

### D8: The implementation exposes no record

The implementation of the context holds what it needs privately and has no member that returns the agent context or the
execution context, so a downcast reaches nothing. An architecture test pins that no member of the context and of the view
of the documents, and no member of a type that they return, returns the agent context, the execution context or the
agent configuration. The rule is limited to these types because the gateway tool SPI in the same package takes the agent
context.

## Consequences

* A tool cannot read the stored messages through the members of the context. The raw variables of the job remain an
  accepted escape hatch (D2).
* A tool that read the agent context or the execution context has no replacement for the members it used until a narrow
  member is added. The SPI is new in 8.11 and experimental, so no released version has the old context.
* A new member is a change of the context, its implementation and the tests of the context. It does not break tools.
* A tool can create documents in the tenant of the job and can list the documents of the agent without a further change
  of the SPI.

## Follow-up

* **Narrow configuration members.** A setting of the configuration that a tool needs, such as the memory settings, is
  added as a member of the context when a tool needs it.
* **The gateway tool SPI.** `GatewayToolHandler` and its related types still hand extensions the full agent context. A
  context of their own, like the one of a runtime tool, closes this.
* **The raw variables of the job.** A job context of the connector SDK without the variables, or with the variables
  restricted to what the process passed in, closes D2.
