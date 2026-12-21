# Gateway tool ownership in the tool definition metadata

* Deciders: Agentic AI Team
* Date: Dec 21, 2026

## Status

**Accepted**. Extends [ADR 004](004-document-handling-in-tool-call-results.md) and
[ADR 030](030-documents-of-gateway-tool-results-without-the-feature.md), which stay as they are.

## Context and Problem Statement

A gateway tool handler provides tools that the agent does not model as elements of the process: the MCP and A2A
handlers each turn one process element into many tool definitions. The agent must know, for a stored tool definition or
a tool call, which handler owns it and which element it comes from.

Until now the answer came from the tool name. Each handler recognized its own prefix (`GatewayToolHandler.isGatewayManaged`)
and parsed the element ID out of it (`GatewayToolHandler.resolveElementId`). This has three problems:

* The prefix and the process share one name space. A tool element of the process whose ID looks like a prefixed name is
  taken for a gateway tool, and the agent sends its calls to the wrong place.
* Every handler must invent a prefix that cannot collide with a process element ID or with another handler. A custom
  handler cannot be sure that it succeeds.
* A new kind of gateway tool, such as a sandbox, would repeat the same scheme and could not own tools that have a
  natural name.

## Decision Drivers

* **One owner for each tool, read from data**: the owner of a stored tool definition does not depend on how the name
  looks.
* **A small extension point**: a handler states what it owns once, when it discovers its tools.
* **Agents that already run keep running**: an agent that was started before 8.11 stores definitions without the new
  data, and an upgrade to 8.11 must not stop it.
* **No new stored state**: the stored agent context gets no marker, no new field and no schema version for this change.
* **No guess**: a tool that nobody can claim is an error that the operator sees, not a silent process tool.

## Considered Options

1. Keep the name prefixes as the ownership rule and document that process element IDs must not look like them.
2. Store the owner in the tool definition as `metadata.gateway` (`type` and `elementId`), read every lookup from it, and
   upgrade the stored definitions of agents started before 8.11 once.
3. As option 2, and store a marker in the agent context that says that the upgrade is done.
4. As option 2, and bump the schema version of the agent context with an `AgentContextSchemaMigration` that writes the
   metadata.

## Decision Outcome

Chosen option: **Option 2**. Option 1 keeps the collision and the prefix problem of custom handlers and gives a sandbox
handler no way out. Options 3 and 4 add stored state for a condition that the stored data already shows.

### The owner is in the metadata

Every tool definition that a gateway tool handler discovers carries `metadata.gateway = {type, elementId}`: the type of
the handler that owns it and the ID of the process element that it comes from. The handler writes it in
`handleToolDiscoveryResults`. A lookup of the owner of a tool, in the agent, in the registry and in the handlers, reads
only this metadata. A tool definition without it is a tool of the process, whatever its name. The metadata is not part of
the configuration fingerprint, because it does not change what the model sees.

The registry has no name fallback anymore, and no lookup calls `GatewayToolHandler.isGatewayManaged(String)` or
`GatewayToolHandler.resolveElementId(String)`.

### One upgrade for agents started before 8.11

A stored definition of an agent that started before 8.11 has no metadata. The agent upgrades the stored context on every
job, right after it loads it and before any other step: for each stored definition without `metadata.gateway` whose name
is not the element ID of a tool of the process, exactly one gateway tool handler must claim the name. The claim is a new
default method of the handler, `elementIdOfLegacyToolName`, that returns the element ID or empty. MCP and A2A implement
it with their old prefix parsing. A custom handler implements it only when agents started before 8.11 use it. The agent
writes the type of the claiming handler and the element ID into the definition. If more than one handler claims the name,
the job raises the incident `GATEWAY_TOOL_OWNER_NOT_FOUND`. So does a name that no handler claims, with one exception.

The names of the tool elements of the current process are excluded first, so that a process tool whose ID looks like a
prefixed name stays a process tool. The exclusion cannot see a tool that the process no longer has. If a process
instance migration removes a process tool and a handler claims its name, the upgrade turns the stored definition into a
gateway tool, and the migration check does not report it as missing. This is the result that the name-based resolution of
8.10 gave for the same name.

### A name that nobody claims after a process instance migration

On a job that runs on another process definition than the stored one, which is the same check that detects a process
instance migration, the upgrade leaves a name that no handler claims as it is, and still upgrades the claimed ones. The
check of the tool definitions that follows then reports the tool as `MIGRATION_MISSING_TOOLS`, as it did before this
decision. The reason is that the name alone cannot tell a process tool that the migration removed from a gateway tool whose
handler is gone, and on a migration job the first is by far the likelier. The message of the migration check is the more
useful one for the operator. On every other job nothing changed the process, so an unclaimed name is an error of the agent
and ends in `GATEWAY_TOOL_OWNER_NOT_FOUND`. Two claims fail on every job, because they are never caused by a migration.

### Why there is no stored marker and no schema bump

The upgrade is idempotent and cheap: it changes only definitions that lack the metadata, and an agent context that has the
metadata everywhere comes back unchanged without a handler call. The stored data is the marker. A separate marker can
disagree with the data, for example after a rollback to an older version, which does not know the metadata and writes
definitions without it into a context that claims to be upgraded. A schema bump would put the upgrade in the schema
migration of the agent context. That migration is static, works on the raw JSON inside the deserializer of the context
and runs without the process and the handlers, but the upgrade needs both: the handlers to claim names and the tool
elements of the process to exclude its own tools. Giving it the registry would couple the model deserialization to the
connector, and a transient marker on the agent context would leak the problem into the model. The upgrade also needs no durable write of its own: a job that
does not store the context repeats the same upgrade next time, and a job that stores it persists the result.

### Positive Consequences

* A process element ID can be anything. It never changes who owns a tool.
* A new handler owns its tools by data and needs no prefix.
* The registry and the handlers have one rule to read the owner, and the agent context has no new field.

### Negative Consequences

* A custom handler that does not write the metadata gets tools that the agent treats as tools of the process. The SPI
  documents the obligation, and the breaking changes of Camunda 8.11 record it.
* Every job of an agent that has stored context resolves the tool elements of the process, to tell process tools from
  gateway tools. The task flavor caches the process definition.

## Follow-up

* **A custom handler that forgets the metadata.** The registry could check, after `handleToolDiscoveryResults`, that every
  definition that a handler returns carries its own `metadata.gateway`, and raise an error otherwise.
