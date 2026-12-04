# Flag failed tool call results with a result property

* Deciders: Agentic AI Team
* Date: Dec 1, 2026

## Status

**Accepted**. Extends [ADR 016](016-runtime-tools.md) and closes its follow-up "An error flag on the tool result".

## Context and Problem Statement

The agent sends a rejection to the model when a tool call fails the admission check, and a runtime tool sends an error
message when it fails. Both reach the model as plain text in a tool result. A model API with an error field for tool
results, such as `is_error` of the Anthropic API, lets the model tell a failed call from a successful one without
reading the text. The agent has no way to tell a provider that a tool call result is a failure.

The agent needs a marker on the tool call result. The marker is stored with the conversation in each conversation store,
and it passes through each step that rebuilds a result before the request. A stored result that has no marker, or a
marker of another type, stays valid.

## Decision Drivers

* **Compatible stored state**: a result that was stored before the marker existed loads and reads as not failed. A
  running process instance keeps its behavior.
* **No collision with stored keys**: a result keeps the top-level keys of a process result, so a new name must not take
  over a key that process developers already send.
* **One owner**: the rule for writing and for reading the marker lives in one type, and each store and rebuild keeps it
  without code of its own.
* **No change of the request for a result without the marker**: a provider request for such a result is the same as
  before.
* **No data in the marker**: it carries no text that a provider has to strip or escape.

## Considered Options

1. A new record component `error` of the tool call result.
2. An entry `toolCallError` in the `properties` of the tool call result, read as the boolean `true` only.
3. A marker inside the content of the result.
4. No marker.

## Decision Outcome

Chosen option: **Option 2, the property `toolCallError`**, because the tool call result already keeps unknown top-level
keys in `properties` through each store and each wither, as it does for `interrupted`. The marker needs no new component
and no new schema version.

Option 1 collides with a top-level `error` key that a process tool can return and that stored 8.9 data can hold. Option 3
puts the marker into the text that the model reads, and each provider converter would have to strip it. Option 4 leaves
the model without the signal.

### D1: One writer and one reader

`ToolCallResultContent` owns both. A method returns a copy of the result with the marker set to `true`, and a method
reads the marker as `true` only. A string `"true"`, a number or `false` reads as not failed. The reader is excluded from
the JSON, so a result without the marker serializes as before and a flagged result writes the key once.

### D2: What the runtime flags

The runtime flags the result of each rejected tool call and the result of each runtime tool that returns an error. It
does not flag the result of a process tool, and it does not flag the result that the agent writes for a cancelled call,
which has its own marker `interrupted`. A process developer who returns `toolCallError: true` from a process tool gets a
flagged result. This holds for MCP and A2A tools too.

### D3: The provider mapping

The Anthropic converter sends the error field for a flagged result, and only for it. Bedrock Converse gets no `status`
field, because the field is not accepted by every model family behind it. The other providers get the text, as before.
A real-provider smoke test checks that the provider accepts the error field with the content that the agent sends.
The agent instance history shows no marker.

## Consequences

* The marker adds an optional top-level key to a stored result. An older connector version that reads it keeps the key in
  `properties` and ignores it.
* A JSON `null` as the value of `toolCallError` fails the load of the result. This holds today for each top-level key of
  a result, and this decision keeps it.
* A process tool result that carries `toolCallError: true` is flagged. For MCP and A2A tools, the gateway tool handler
  registry copies the top-level keys of the input result to the result that the handler rebuilds.
* A rejection that was stored before an upgrade, with its batch still open, gets a flagged result when the batch is
  built after the upgrade. A runtime tool result that was stored before the upgrade stays unflagged.
* The result that the agent writes for a cancelled call is not flagged.

## Follow-up

* **MCP `isError`.** An MCP tool result with `isError: true` can be flagged by the MCP handler. It needs a decision on
  how the handler maps the field.
* **Bedrock `status`.** The field can be sent per model family when a model family accepts it.
* **Engine status field.** A status field for tool results in the engine API would make the marker visible to the engine.
