# Stored form of documents and their expansion for the model

* Deciders: Agentic AI Team
* Date: Nov 30, 2026

## Status

**Accepted**. Extends [ADR 021](021-document-handling-per-agent-instance.md) and [ADR 018](018-document-flow.md), which stay
as they are. [ADR 029](029-document-blocks-in-the-agent-instance-history.md) extends it with the typed link between a
handle and its document, which the clause "History contract for consumers" left as a request to the engine and Operate:
the `handle` and the `delivery` of a document block, and the argument documents of a tool call.

## Context and Problem Statement

[ADR 018](018-document-flow.md) stores a document of an agent instance that tracks its documents as a document block in
the conversation, and [ADR 021](021-document-handling-per-agent-instance.md) left the stored form open. The
implementation has these problems:

* **Two stored forms.** A tool result that *is* a document becomes a document block. A document nested in an object
  stays the full reference of the connector SDK, in the stored conversation and in the agent documents.
* **A block that no provider reads.** The document block is a `Content` subtype. Every provider converter, native and
  LangChain4j, has a branch that can only fail on it.
* **The stored form depends on the Camunda reference.** A document without a store reference, such as one the agent
  converts or creates, and external or inline references
  ([#5587](https://github.com/camunda/connectors/issues/5587), Agentic AI: support external and inline document
  references in agents with the documents feature) have no clean stored form.
* **Placement is stored.** The sentence "The content of X follows in the next message." and the message with the content
  are written into the stored conversation when the turn is built. A placement per model, content type or tool is not
  possible without changing stored data.
* **Two halves per setting.** The builder of the tool call result input holds one method per document setting, and the
  document handling only forwards to it.
* **Two renderers.** The agent instance history renders documents on its own, next to the expansion for the model, and
  reads the document setting itself.

## Decision Drivers

* **One term per concept**: every name of the document flow means one thing (see the glossary below).
* **One place for document references**: the agent documents hold the references, the conversation holds ids.
* **No closed doors**: external and inline references
  ([#5587](https://github.com/camunda/connectors/issues/5587), Agentic AI: support external and inline document
  references in agents with the documents feature) and a placement per provider, model, content type or tool
  configuration need no change of the stored form.
* **Stable requests**: the expansion of a message depends on the message and the agent documents only.
* **History written once**: the engine keeps the first write of a history item id, so each item is written once, with
  its final content.
* **Running instances keep running**: an instance that does not track its documents (8.10 instances, new instances
  with the setting off) keeps its stored form, wire form and history byte for byte.

## Considered Options

1. Keep the document block in the `Content` hierarchy and add a second block for nested documents.
2. Store the handle the model reads.
3. Store an id-only marker at the position of the document in the data, expand it for each request, and render the
   history from the stored form in the core.

## Decision Outcome

Chosen option: **Option 3**. Option 1 keeps a content type that no provider reads and still stores the placement.
Option 2 stores what the model reads: the handle fields come from the agent documents, so a stored handle is a second
copy that can disagree, and a handle typed by a user would look like a stored one.

### Glossary

| Term | Meaning |
| --- | --- |
| **Agent document** | An entry of the agent documents: id, origin and document reference (`AgentDocument`). |
| **Document id** | `doc_` and 12 hexadecimal characters, derived from the kind and the identity of the reference (`AgentDocumentId`). |
| **Document handle** | The JSON the model reads and passes to tools, `{"type":"camunda.agenticai.documentHandle","id":…,"fileName":…,"contentType":…,"size":…}` (`AgentDocumentHandle`). |
| **Document marker** | The JSON in the stored conversation where a document sits, `{"type":"camunda.agenticai.documentMarker","id":…}`, with `"delivery":"content"` for the delivery `content` (`AgentDocumentMarker`). |
| **Literal** | `{"type":"camunda.agenticai.literal","value":…}`: wraps one incoming object whose `type` is a reserved value (`ReservedTypeLiteral`). |
| **Delivery** | `reference` (default) or `content`: what the model gets for a document. An intent, stored on the marker. |
| **Placement** | Where the expansion puts the content of a document in one request. A fixed rule of the expansion, never stored. |
| **Derived item** | A message that the expansion adds and that is not stored, such as the message with the content after the tool results. Only for instances that track their documents. |
| **Document message** | The stored user message after the tool results of an instance that does not track its documents: a preamble, then per document its `<doc .../>` tag and the document (8.10 form). Not a derived item. |
| **Arrived result documents** | What the handling makes of one arrived tool call result besides its stored content, in memory for one job: the agent documents to register and the pairs of the document message (`ArrivedResultDocuments`). |
| **Document block** | The history block for a document (`DOCUMENT`), with its Camunda document reference. The meaning of ADR 018, a block of the conversation, ends with this decision. |

### The stored form

An instance that tracks its documents stores a document as a marker at its position inside the object content of a
message: at the top level (a user prompt document, a tool result that is a document) and nested at any depth of an
object (tool results, events). The marker holds the `type`, the `id` and, for the delivery `content`, the `delivery`. It
holds no file name, content type or placement. Only the agent documents hold references.

The `Content` hierarchy keeps only content that a provider reads. The document block of ADR 018 leaves the
conversation.

The marker and the literal are a JSON contract of `aiagent-model`, next to the handle, so each JSON contract has one
owner. In the stored data a marker is a plain map: a conversation store sees opaque JSON and needs no new code.

The stored form does not depend on the Camunda reference. A marker names an agent document by its id, and the
expansion and the history reach the reference only through the agent documents. Supporting another kind of reference
changes the agent document and the id, not the stored form. `AgentDocument.of` and `AgentDocumentHandle` cast the
reference to the Camunda reference; [#5587](https://github.com/camunda/connectors/issues/5587) (Agentic AI: support
external and inline document references in agents with the documents feature) replaces the casts with a switch over the
kind of reference.

### Reserved types and literals

The `type` values `camunda.agenticai.documentMarker` and `camunda.agenticai.literal` are reserved. An incoming object
whose `type` is reserved is wrapped in a literal when it enters the conversation. The literal escapes this one object,
not its subtree: its fields are treated like any other data, so a document inside becomes a marker and a nested reserved
object gets its own literal. The expansion unwraps the literal one level. Marker-shaped data, such as the stored
conversation of another agent in a tool result, reaches the model unchanged as data and registers nothing.

An incoming handle is not reserved: it stays data, as a handle the model writes into a tool argument.

The purpose is data integrity and stable rendering, not security: a marker can only name an id of the agent documents
of its own instance.

### One shape of markers

One walk turns a raw object into its stored form (`mark`): it finds the documents of the object, also inside typed
records such as the results of gateway tools, ingests them with `AgentDocument.ingest` (the one owner of the support
check, the error that names the origin, and the dedupe), and only then writes the markers from the ingested ids and
wraps reserved data in literals. It runs once per item, when the item arrives. It needs no agent documents: the id
comes from the reference and the delivery is known on arrival. A content request of a runtime tool (an id only) appends
a marker with the delivery `content` to the stored result of the call, after the check that the id is known, without a
walk (`AgentDocumentMarker.content`). `AgentDocumentMarker` owns the shape of every marker, so both write the same
shape.

The reverse walk (`render`) turns markers into handles from the agent documents and unwraps literals. The expansion and
the history use it. The summary of a tool result for the long-term memory of AWS AgentCore shows the stored form, like
every other persisted place; only the two presentations, the request to the model and the agent instance history, render
from the agent documents.

The walk class (`DocumentMarkerCodec`) is a replaceable bean. A replacement keeps these contracts: the handle shape,
which `DocumentParameterResolver` decodes, the document parameter schema names, and the history consumers read; a
marker is the JSON object of `AgentDocumentMarker` (`toMap`), which the agent also reads and writes without the codec; a marker id
equals the id of the agent document (`AgentDocumentId.of`); `mark` returns in `Marked.documents` the ingested agent
document of every marker it writes; the reserved types and their literals; and the stored conversation of a running
instance keeps the format it was written in, also when a replacement is added or removed.

The untracked path and the default document extraction of gateway tool handlers keep their own walk until
[#10381](https://github.com/camunda/connectors/issues/10381) (Agentic AI: remove the document extraction of gateway
tool handlers) removes both with the untracked path.

### The expansion and the placement

The expansion turns the stored window into the request. It is pure: the expansion of a message depends on the message
and the agent documents (append-only, the first entry of an id wins) only, never on later messages.

* A top-level marker becomes the handle as text. A nested marker becomes the handle object in place. A literal is
  unwrapped one level and its fields are expanded like any other data.
* The expansion replaces every marker it visits, also inside literals. The only marker-shaped objects in its output are
  unwrapped literals, incoming data.
* Where content goes is a fixed rule of the expansion: the content of a document with the delivery `content` in a tool
  result goes into one derived message after the tool result message, and the content of a user prompt document with
  the delivery `content` follows its handle in the user message. The placement is never stored, so a placement per
  provider or model ([#10417](https://github.com/camunda/connectors/issues/10417), Agentic AI: check document content
  against what the model provider reads before adding it) changes only the expansion, not the stored form.
* A replacement that changes where content goes overrides `withDerivedMessages`, which the expansion and the history
  view both use; `expand` calls it for every request.
* The derived message starts with the sentence "Content of the documents from the tool results above (added by the
  system):". The tool result shows its data and the handles.
* An event is stored with its markers in place, like a tool result. Its handles are in the object only, without a
  preamble or a list of handles after it. A later delivery `content` for events changes only the delivery passed to
  `mark`.

An instance that does not track its documents keeps its stored form, with the references of the connector SDK and the
document message, and the expansion passes it through.

### The document handling speaks documents only

The document handling of ADR 021 stays in `aiagent.agent` and stays sealed. Its operations speak documents only: the
arrival of a tool call result (its entry: the stored result, its arrived result documents and its effects), the
document message of a batch, the documents of the user prompt and of an event, the expansion, the history view, the
history view of arrived results and the check of document parameters.
The builder of the tool call result input does not depend on the setting: it builds the result message, checks the
effects and the response document selections, and asks the handling for the document parts.

The handling acts once per result, when it arrives: it writes the stored form, collects the documents to register and,
for an instance that does not track its documents, the pairs of its document message, and rejects a document effect of
a runtime tool, which only an instance that tracks its documents supports. For a process tool result this is before
the job can end in a deferred completion, so a document that is not a Camunda document fails the job that brings it
in. The arrival returns the entry of the result in its batch (`ToolCallBatch.Entry`): the stored result, its documents
(`ArrivedResultDocuments`) and its checked effects, so one call owns both the check and the entry. The entry lives for
one job; the gateway tool SPI runs once per result, on the result as the process returned it.

### The history view in the core

The core renders the history view of a message and the agent instance client only maps and writes it. The view uses the
existing content types: for an instance that tracks its documents every marker becomes its handle object, each block
with handles is followed by one document block per known document, and literals are unwrapped; for an instance that
does not track its documents the view is
the stored message, unchanged. The view reads only the stored form and the agent documents. It uses the same `render`,
`AgentDocumentHandle.of` and `DocumentRestorer` as the expansion and differs only in the format: a handle object and a
document block for every document, where the expansion writes the handle text and the content only for the delivery
`content` next to the handle. The history no longer reads the document setting: the client knows no agent documents,
renderer or setting.

* **Invariant.** The history view of a stored item depends only on the item and the delivery of its documents, never on
  the placement, the model, other items of the batch or the window. A document block is the card of its document: it
  follows each handle that the agent writes, also where the model reads only the handle. A content marker in a tool
  result records that the result asks for the content; the model reads only the handle there. The placement shows in
  the derived items: a derived item exists when the expansion puts content in a user message after the tool results,
  and it shows what that message holds.
* **Derived items.** Where content goes changes only the bytes on the wire and the derived items. A derived item is
  written once, at the start of the turn, under an id derived from the id of the first tool call of the batch, so a job that
  runs again writes the same id. The derived item travels to the history as a message, whose id is a UUID, so its id is
  the name-based UUID of `<id of the first tool call>:documents`. The expansion builds the derived message; the history gets that message and renders
  it with the view.
* **Deferred completion.** A deferred completion and the start of the turn write the same history items by
  construction: the deferred completion renders the arrived results with the same view
  (`DocumentHandling.historyViewOfArrivedResults`), against the agent documents of the job and the documents of the
  arrived results, registered in call order in memory. The derived items are written only at the start of the turn,
  under their stable id.
* **Known limit.** The handle fields come from the agent documents when the document is known. One Camunda document
  that is new in a batch and returned by two parallel tools with different metadata shows its own metadata in the
  deferred history item, while the model reads the metadata of the first call in call order.

### History contract for consumers

A history item holds no marker. A consumer recognizes a handle by its `type` (`camunda.agenticai.documentHandle`). The
`id` is opaque, and a document block has no field for it. In an item, each block that holds handles is followed by the
document blocks of its documents, one per document, in the order of their first handle in that block. A handle whose id
the agent does not know (its stored conversation and its agent context are out of step) has no document block. Only a
handle that the agent writes for a document of its own is followed by its document block. A handle in incoming data is
data: a handle that the model puts in a tool argument that is not a document parameter, and that the tool returns, is
shown as it arrived, without a document block, also when the agent knows its id. A typed
link between a handle and its document block is a request to the engine and Operate, not part of this decision.

### Rejected options

* *Keep the signature of the agent instance client and carry the setting in a separate parameter object.* The client
  keeps reading the setting and rendering documents.
* *Store the handle.* A second copy of the agent document that can disagree.
* *Reuse the `Content` hierarchy for the marker.* Every provider converter keeps a branch that can only fail.
* *A bare reserved key instead of a reserved `type`.* An incoming object with that key cannot be told apart.
* *The history from the expanded request, at the start of the turn only.* A deferred completion writes its items
  before the request exists, and an item would depend on the placement.
* *Partial ingest for the deferred history.* A new document of a deferred result would have no handle fields and no
  document block.
* *A literal that freezes its subtree.* A document inside reserved data would stay a reference of the connector SDK in
  the stored form.
* *Fail the job on reserved data.* The result of a tool or the event that holds such data cannot change, so the job
  would fail on each retry.
* *No escaping.* Marker-shaped data would expand into a handle of an unrelated document.
* *A placement seam before [#10417](https://github.com/camunda/connectors/issues/10417).* Its shape is unknown: a
  placement needs the provider, the content type and the size. A value with one fixed instance would only be threaded
  through the request handler; the fixed rule of the expansion changes in one place when #10417 gives it its input.
* *Widen the reference of the agent document in this decision.* It belongs to
  [#5587](https://github.com/camunda/connectors/issues/5587) (Agentic AI: support external and inline document
  references in agents with the documents feature).

### Positive Consequences

* One stored form for every document of an instance that tracks its documents, at its position in the data.
* No provider sees a content type it cannot read.
* A new placement or a new kind of reference changes no stored data.
* The history is rendered in one place, from the stored form, and is written once.

### Negative Consequences

* The stored conversation of an 8.11 alpha instance that tracks its documents is not readable after the change.
* The first request after the upgrade breaks the prompt cache of an instance that tracks its documents once.
* Models read the content sentence in the derived message and no repeated event handles; only the deterministic tests
  cover the model-facing wording.

## Follow-up

* **The handling in `aiagent.document`.** Moving the handling next to the walk, and unsealing it, needs an extraction
  interface per result and an exception of its own for document parameters, so that no package cycle closes. The entry
  of a result (`ToolCallBatch.Entry`, the outcome of an arrival) moves with the handling to `aiagent.document`, renamed;
  the batch then depends on `aiagent.document`, the allowed direction.
* **A placement per provider.** A capability declaration of the chat model SPI gives the expansion its input
  ([#10417](https://github.com/camunda/connectors/issues/10417), Agentic AI: check document content against what the
  model provider reads before adding it).
