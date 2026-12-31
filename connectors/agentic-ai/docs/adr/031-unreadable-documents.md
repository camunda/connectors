# Documents whose content type the model provider cannot read

* Deciders: Agentic AI Team
* Date: Dec 18, 2026

## Status

**Accepted**. Extends [ADR 029](029-unavailable-documents.md) and [ADR 018](018-document-flow.md), which stay as they
are. It refines one consequence of ADR 029, see D2.

## Context and Problem Statement

The converter of a model provider turns each document that the model call sends into a block of the request, by the
content type of the document. A built-in converter converts images, PDF and text types; a document of another type, such
as an archive, or a document without a content type makes it throw. The model call fails, the job fails, and the stored
conversation does not change, so every retry and every later job fails the same way
([#11582](https://github.com/camunda/connectors/issues/11582)). The document can be a document of the user prompt or one
that `c8__load_document` adds. [ADR 029](029-unavailable-documents.md) lets the agent continue when a document is
missing; a document that the provider cannot read still stops it.

## Decision Drivers

* **Agents should continue**: the handle tells the model the name and the type of the document, so it can say that it
  cannot read it, or choose another way.
* **Only the converter knows**: what a provider converts is in its converter. A declaration of what each provider reads
  belongs to the capability matrix ([#10023](https://github.com/camunda/connectors/issues/10023)).
* **The expansion is pure and stored messages do not change**: the same drivers as in ADR 029.
* **Nothing changes for what does not catch it**: an instance that does not track its documents, a custom chat model
  provider and a path that never catches the failure keep the incident with the same error code and message.
* **No integration code shared by providers**: the native providers and the LangChain4j bridge share none.

## Considered Options

1. Declare in the `ChatModel` SPI which content types a provider reads, and leave out the content of the others.
2. Let the failure of the converter name the document, and call the model again with a note in place of its content.
3. Mark the agent document as unreadable, as ADR 029 does for an unavailable one.

## Decision Outcome

Chosen option: **Option 2, a reactive gate on the failure of the converter**. Option 1 copies what each converter knows
into a second list that has to agree with it, belongs to the capability matrix, and would not cover a document that the
API of the provider rejects. Option 3 stores a fact that depends on the provider and the model of the call, which a
configuration change can switch while the agent instance lives.

### D1: The converter names the document

A converter that cannot convert the content type of a document, or finds it unset, attaches an
`AgentDocumentUnreadableException` as the cause of the exception it throws. It keeps the type, the error code and the
message of that exception. The converter attaches it only for a document that the expansion restored for the model call,
and it names that agent document; the exception of a converter for any other document has no such cause. A provider that
wraps the failure keeps the cause chain, as for ADR 029.

### D2: The exception is an agent exception, attached as the cause

`AgentDocumentUnreadableException` lives in the document package of the agent, like the exception of ADR 029, and both
extend `AgentDocumentContentException`, so the model call looks up one type in the cause chain. It is not
integration code that the native providers and the LangChain4j bridge share: each converter only attaches a type of the
agent, and the LangChain4j bridge has no error code to carry the fact. Attaching it as the cause, in place of throwing it,
keeps what the runtime reads at the top of the failure unchanged. Instances that do not track their documents, and every
path that does not catch it, still fail with the same code and message.

This refines the consequence of ADR 029 that the providers keep their converters without document code: they still have
no code for markers or agent documents, and they now name the document they cannot convert.

### D3: Per model call only

The documents that the provider cannot read are a set that lives for one model call. Nothing is marked or stored, and
the next model call of the job tries the content again. The model call repeats while each failure adds a document that
it has not handled yet, with the missing documents of ADR 029 handled once as before. A failure for a handled document,
and any other failure, fails the job.

Each time the model call sends the note, it logs a warning that names the agent document. The warning is the evidence of
the fallback, because nothing is stored. The missing documents of ADR 029 log at info level: their mark in the agent
documents is the evidence there.

### D4: The note

The expansion renders the content of such a document as a fixed sentence after its handle: that the model provider
cannot read the content of the document, with its content type or "no content type". It stands in the same places as the
sentence of ADR 029, in a user message and in the derived message, and the sentence of ADR 029 wins for a document that is
unavailable. The sentence does not depend on the provider, so a request stays stable within the model call.

### D5: What stays an incident

A document that the converter accepts and the API of the provider rejects, such as a size or page limit, a model without
image or PDF input, or a broken file. An unparseable content type in the LangChain4j bridge. A custom
`DocumentToContentConverter` bean and a custom chat model provider that do not attach the exception. An instance without
the `documents` feature, because its documents are not agent documents, as in ADR 029.

## Consequences

### Positive Consequences

* An archive, or a document without a content type, no longer stops an agent instance that tracks its documents.
* The retry does not reach the API of the provider: the converter fails while it builds the request.
* Stored messages, agent documents and conversation stores do not change.

### Negative Consequences

* Every model call that sends an unreadable document fails once for it, and is retried, until the document leaves the
  window.
* Each retry expands the window again, so the converter reads the content of the documents in front of the unreadable one
  again, once for each unreadable document.
* A provider API that rejects a document the converter accepts still fails the job.
* The model learns about the document from the note and the handle only.

## Follow-up

* **A declared capability.** The capability matrix ([#10023](https://github.com/camunda/connectors/issues/10023)) can let
  the expansion decide before the call. The note of D4 stays.
* **The note in agent instance history.** The agent instance API has no item for the note, so the history does not show
  it. Add one when the API supports it.
