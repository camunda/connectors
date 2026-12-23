# Flag failed tool call results

* Deciders: Agentic AI Team
* Date: Dec 1, 2026

## Status

**Accepted**. Extends [ADR 016](016-runtime-tools.md) and closes its follow-up "An error flag on the tool result". Partly superseded by [ADR 026](026-drop-tool-call-error-values-that-are-no-flag.md) (D1, reading of non-boolean values).

## Context and Problem Statement

The agent sends a rejection to the model when a tool call fails the admission check, and a runtime tool sends an error
message when it fails. Both reach the model as plain text in a tool result. A model API with an error field for tool
results, such as `is_error` of the Anthropic API, lets the model tell a failed call from a successful one without
reading the text. The agent has no way to tell a provider that a tool call result is a failure.

The agent needs a marker on the tool call result. The marker is stored with the conversation in each conversation store,
and it passes through each step that rebuilds a result before the request. A stored result that has no marker stays
valid.

## Decision Drivers

* **Compatible stored state**: a result that was stored before the marker existed loads and reads as not failed. A
  running process instance keeps its behavior.
* **No collision with stored keys**: a result keeps the top-level keys of a process result, so a new name must not take
  over a key that process developers already send.
* **A core field**: the agent sets the marker, the providers read it, and more uses are expected. A reader gets a
  boolean without a rule of its own, and the JSON key is defined once for each result type.
* **No change of the request for a result without the marker**: a provider request for such a result is the same as
  before.
* **No data in the marker**: it carries no text that a provider has to strip or escape.

## Considered Options

1. A boolean record component `error` of the tool call result, with the JSON key `toolCallError`.
2. A boolean record component `error` of the tool call result, with the JSON key `error`.
3. An entry `toolCallError` in the `properties` of the tool call result, read as the boolean `true` only.
4. A marker inside the content of the result.
5. No marker.

## Decision Outcome

Chosen option: **Option 1, the record component `error` with the JSON key `toolCallError`**, because the marker is a
core field of the result. A typed component needs no reading rule in each reader, and the JSON key is set once on each
record. A result that is not flagged writes no key, so it needs no new schema version.

Option 2 uses the top-level key `error`, which can collide with a key that a custom output element sets. Option 3 keeps
the marker in an untyped map, so each reader needs a rule for its value. Option 4 puts the marker into the text that the
model reads, and each provider converter would have to strip it. Option 5 leaves the model without the signal.

### D1: One component on both result types

`ToolCallResult` and `ToolCallResultContent` have the component `error` with the JSON key `toolCallError`.
The key is written only for a flagged result, so a result without the marker serializes as before. Values that Jackson
reads as a boolean, such as the strings `"true"` and `"false"` or an integer, count, and `null` reads as not flagged.
Other values, such as an object, a decimal number or the string `"boom"`, fail the load. Each step that builds a result
from another one copies the flag.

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
* A result without the marker serializes and reaches the provider as before.
* A `toolCallError` value that Jackson cannot read as a boolean, such as an object, a decimal number or the string
  `"boom"`, fails the load of the result, also of a result that an earlier version stored. Before, a process tool result
  kept any value of this key in `properties`. Values that Jackson reads as a boolean, such as the strings `"true"` and
  `"false"` or an integer, count, and `null` reads as not flagged.
* A process tool result that carries `toolCallError: true` is flagged. For MCP and A2A tools, the gateway tool handler
  registry flags the result that the handler rebuilds when the input result is flagged.
* A rejection that was stored before an upgrade, with its batch still open, gets a flagged result when the batch is
  built after the upgrade. A runtime tool result that was stored before the upgrade stays unflagged.
* The result that the agent writes for a cancelled call is not flagged.

## Follow-up

* **MCP `isError`.** An MCP tool result with `isError: true` can be flagged by the MCP handler. It needs a decision on
  how the handler maps the field.
* **Bedrock `status`.** The field can be sent per model family when a model family accepts it.
* **Engine status field.** A status field for tool results in the engine API would make the marker visible to the engine.
