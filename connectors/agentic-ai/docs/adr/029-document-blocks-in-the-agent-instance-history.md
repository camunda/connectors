# Typed document blocks and argument documents in the agent instance history

* Deciders: Agentic AI Team
* Date: Dec 18, 2026

## Status

**Accepted**. Extends [ADR 022](022-stored-form-of-documents.md) with the typed link between a handle and its document,
which the clause "History contract for consumers" of that ADR left as a request to the engine and Operate. The rest of
ADR 022 stays as it is.

## Context and Problem Statement

The agent instance history shows a document as a handle object followed by a `DOCUMENT` block, which is the card of the
document. A reader of the history cannot tell what the model got of the file: the content and the handle only look the
same. A document that the model passed to a tool as a handle in the arguments of a call is in the arguments as JSON, and
nothing links that handle to a document that a user can open.

The reader needs two facts. For a document block, it needs which handle the model read for the document and what the
model got of the document in that message. For a tool call, it needs which Camunda documents the call got in its
arguments and which handle stands for each of them. Today the reader would guess both from the shape of the items. The
guess breaks when a document is in two places of one item, when the content goes into a derived message, and when
another writer of the history writes a block.

## Decision Drivers

* **The history tells the truth about the model request**: a tag that is wrong is worse than none.
* **One owner of the rule**: where the content of a document goes is decided once, in the expansion for the model.
* **Additive for every reader and writer**: a block that an 8.10 cluster stored, and a block that another writer sends,
  keep their meaning.
* **No tool knowledge in the history**: the connector knows no tool name and reads no tool definition to find a document.
* **A reader marks a handle by what is stored**: matching needs the same handle that the model read, not a lookup.
* **The conversation stores nothing new**: the history writes what the connector can compute from the conversation.

## Considered Options

1. The reader infers the delivery and the documents of a call from the items.
2. A typed `handle` and `delivery` on the `DOCUMENT` block, and `argumentDocuments` on the tool call entry, written by
   the connector.
3. A block of the result item for each document that the call took, with a delivery that says that the model got nothing.

## Decision Outcome

Chosen option: **Option 2**, because the writer knows the facts and the reader would have to guess them.

The `DOCUMENT` block of the history API has two fields:

* `handle`: the handle that the model read for the document, with the non-blank strings `type` and `id` and no other
  property. The API names no handle type: each writer picks its own. A reader matches a handle in the raw JSON of an item
  by `type` and `id`.
* `delivery`: `CONTENT` or `REFERENCE`. An absent value means `CONTENT`, the meaning of a document block before the field
  existed. `REFERENCE` means that the model got the handle only. `CONTENT` means that the model got the content of the
  file, next to the handle or in the derived message that follows the tool results.

The entry of a tool call, in an `ASSISTANT` item and in the `TOOL_RESULT` item that answers the call, has an optional
`argumentDocuments`. Each entry holds the `handle` that stands for a document in the arguments and the
`documentReference` of the Camunda document. Absent or empty means that the call got no document in its arguments. A
document that a call took in its arguments is not a block of its result: the result shows what the tool returned.

The connector writes the fields for an agent instance that tracks its documents:

* **Each document block carries the handle and the delivery.** The delivery is `CONTENT` when the rule of the expansion
  puts the content of the document next to its handle in that message ([ADR 022](022-stored-form-of-documents.md#the-expansion-and-the-placement)),
  and `REFERENCE` otherwise. The content in a derived message shows in the derived item. The tool result that asked for
  it has the `REFERENCE` block.
* **The argument documents are found in the arguments of each call that was not rejected.** The walk goes through
  objects, lists and JSON text at any depth and keeps each document that the agent knows once. It reads no tool
  definition and no tool name, so a handle in any argument counts, also in an argument that is no document parameter.
  A rejected call and a handle that the agent does not know give none. The document handling of the instance owns the
  walk, so an instance that does not track its documents has none by the same call.
* **A JSON block keeps its handles as the model read them**, followed by the document block.

An instance that does not track its documents writes `delivery: CONTENT` and no handle, and no argument documents: its
documents are content already.

The history writes these facts from the conversation as it is. The conversation stores no handle, no delivery and no
argument document.

Option 1 puts the rule into every reader, which would need the expansion rules and the arguments of every call, and
another writer would have to follow the same guess. Option 3 adds a delivery that says that the model got nothing, and
puts a document block into a result that the tool did not produce. The arguments of the call already own the fact, and
a call that has a document in its arguments is the one place a reader looks for it.

## Consequences

* The history can show what the model got of each file, and Operate can mark a handle in the raw JSON of the arguments
  and of a result. Readers use only `type` and `id` of the handle.
* The model-visible handle keeps its fields `fileName`, `contentType` and `size`; the history handle has only `type` and
  `id`, because a reader needs nothing else to match.
* A history item that has a document in its arguments holds the document reference of each document once more, and
  the history API needs a cluster of the same minor version as the connectors runtime. An 8.10 cluster rejects the
  fields.
* An event result has no call, so it has no argument documents.
* The delivery of a block is what the model request holds. A change of the expansion changes the history with it,
  because the history reads the same rule.
