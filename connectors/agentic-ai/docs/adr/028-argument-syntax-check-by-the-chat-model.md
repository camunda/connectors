# Check the syntax of tool call arguments in the chat model

* Deciders: Agentic AI Team
* Date: Dec 10, 2026

## Status

**Accepted**. Extends [ADR 016](016-runtime-tools.md), which says that a check of the arguments of a call belongs to
admission, and [ADR 020](020-validate-tool-arguments-with-networknt.md), whose schema check of a call this decision skips
for a call that already has a rejection.

## Context and Problem Statement

Some providers send the arguments of a tool call as JSON text. A model can send text that is not one JSON object: cut
off, an array, a scalar, or text after the object. A lenient reader accepts some of it, such as an array with one
object, so a tool could run with arguments the model did not send.

The call must not run. The model must learn why and call the tool again. ADR 016 puts the checks of a call into
admission, but `ToolCall.arguments` is a map, so a text that is not a JSON object cannot reach admission as a `ToolCall`.

## Decision Drivers

* **Decided once, persisted, never run**: the guarantees of ADR 016 for a rejection hold for this one too.
* **One stored form of a call**: `ToolCall` is persisted with the conversation, so a second form of the arguments is
  expensive to keep compatible.
* **One owner per kind of check**: a reader can tell where each rejection comes from.
* **Provider number rules stay with the provider**: Bedrock Converse reads numbers as decimals, the others do not.

## Considered Options

1. The chat model checks the syntax of the argument text and sets the rejection; admission keeps it.
2. A raw text component on `ToolCall`; admission parses it and sets the rejection.

## Decision Outcome

Chosen option: **Option 1**, because the converter is the only place that has the text.

Admission owns the checks that need the state of the agent: whether the tool is offered, whether the document
parameters resolve and whether the arguments match the input schema of the tool. The chat model owns the syntax check of the argument text, because `ToolCall` cannot represent a
text that is not an object. A chat model that finds such text returns the call with no arguments and a rejection that
names the problem. Admission keeps that rejection, sets the kind of an offered tool and makes no other check on the call, so the schema
check of ADR 020 and the document check skip it.
A call of a tool that is not offered gets the rejection for the missing tool instead.

The rejection quotes at most 200 code points of the sent text, the window around the position of the error, so the model
sees the error although the stored call has no arguments. The provider converters share one helper for this, so the
reading rules and the wording exist once.

Option 2 adds a second representation to a persisted model. The converters would still parse the text for a valid call,
as the number rules differ by provider, so the parse would run twice and the new component would hold text that is
discarded when the rejection is built.

## Consequences

* A rejection has two origins: the chat model, for the syntax of the arguments, and admission, for the rest. Both are
  decided before the call runs and persisted with it.
* A new provider that receives the arguments as text uses the shared helper. A provider that gets a parsed object needs
  no check.
* The stored and replayed arguments of a rejected call are `{}`.
