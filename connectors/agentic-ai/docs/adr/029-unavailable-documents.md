# Documents whose content is no longer available

* Deciders: Agentic AI Team
* Date: Dec 18, 2026

## Status

**Accepted**. Extends [ADR 018](018-document-flow.md) and [ADR 022](022-stored-form-of-documents.md), which stay as
they are.

## Context and Problem Statement

An agent instance that tracks its documents sends the content of a document to the model on every model call while the
message that delivers it is in the window: a document of the user prompt or an event with the delivery `content`, a
document of a tool result with the delivery `content`, and a document that `c8__load_document` or another runtime tool
adds with a content effect. The expansion of [ADR 022](022-stored-form-of-documents.md) restores the document, and the
converter of the model provider reads its content while it builds the request.

A Camunda document has a time to live. The AWS and Azure document stores check it when the content is read and answer
404 after it. The GCP store serves an expired document until a lifecycle rule of the bucket deletes it, and the
in-memory and local stores never expire a document. A document can also be deleted before it expires. In each case the
read fails, the model call fails and the job fails. The stored conversation does not change, so every retry and every
later job fails the same way, and the agent instance cannot continue
([#10239](https://github.com/camunda/connectors/issues/10239)).

## Decision Drivers

* **Agents outlive their documents**: an agent that waits for user feedback, a process tool or an event can live
  longer than the time to live of its documents.
* **The expansion is pure**: the expansion of a message depends on the message and the agent documents only, never on
  time, so the request stays stable across calls and the prompt cache holds
  ([ADR 022](022-stored-form-of-documents.md)).
* **Stored messages do not change**: a conversation store can be append-only, such as AWS AgentCore.
* **Only a read can tell**: the metadata holds the time to live, but only the AWS and Azure stores enforce it, and a
  deleted document is known only from the store.
* **No document code in the providers**: a provider converter reads the expanded content and has no branch for
  documents of the agent ([ADR 022](022-stored-form-of-documents.md)).

## Considered Options

1. Compare `expiresAt` with the clock before each model call and leave out the content of an expired document.
2. Leave out the content of a document when its read fails, in every model call, without storing anything.
3. Mark the agent document as unavailable when its read answers 404, and leave out the content of a marked document.

## Decision Outcome

Chosen option: **Option 3, a mark on a 404**. It is the only option that covers a deleted document and keeps the
expansion pure. Option 1 makes the expansion depend on time, cuts off content that the GCP, in-memory and local stores
still serve, and still fails for a document that was deleted before it expired. Option 2 reads a missing document
again in every model call and fails it again, and needs the same recovery on every call.

### D1: The mark

An agent document gets a mark that it is unavailable. The mark has no reason and no timestamp: the model and the agent
need only the fact. It is part of the agent documents in the agent context, not of the conversation, so no stored
message changes and every conversation store keeps working. A mark is never removed. The field is new and omitted when
it is not set, so an agent context without it reads as before.

### D2: Only a read of the content sets the mark

The mark is set when reading the content of a document for a model call answers 404. Nothing compares `expiresAt` with
the clock. An agent that only passes a document on keeps working with it after it expired: a handle in a tool argument,
a document parameter of a process tool and `c8__return_document` do not read the content. A process tool that reads an
expired document stays responsible for it.

Only a 404 sets the mark. Every other error of the read, such as an error of the connection or of the server, fails the
model call with the normal retry behavior.

### D3: All missing documents are found in one retry

A document that the expansion restores throws an exception of its own, which names the agent document, when reading
its content answers 404. The model call catches it, also when a provider wrapped it in another exception. It then
checks every other document of the window whose content is sent and that is not marked yet: it opens the content of the
document and closes it at once. It marks each document that answers 404, expands the window again and calls the model
one more time. A document that goes missing between the check and the second call fails the job, and the next job marks
it.

A plain retry per missing document would read every document in front of it again, once for each missing document.
Opening and closing the content costs a missing document only the response headers. A document that exists can send
part of its content before the download is aborted. The check runs only in the job that finds a missing document.

### D4: A sentence in place of the content

The expansion renders the content of a marked document as a fixed sentence after its handle, that the content of the
document is no longer available. This holds next to the handle in a user message and in the derived message after the
tool results. The handle does not change, so the prompt cache breaks once, at the first message that carried the
content. The model knows from the sentence and from its earlier answers that the content was there before.

### D5: Instances that do not track their documents

An instance without the `documents` feature has no agent documents and so no place for the mark, and its documents are
stored in its messages. Its expired documents keep failing the job. The exception of D3 is thrown and caught on the path
of the instances that track their documents only, in one place, so this can be extended later.

## Consequences

### Positive Consequences

* An expired or deleted document no longer stops an agent instance that tracks its documents.
* The stored messages and the conversation stores do not change.
* A model call without a missing document costs nothing more.
* The providers keep their converters without document code.

### Negative Consequences

* The prompt cache breaks once, when the content of a document in the conversation becomes unavailable.
* The job that finds a missing document reads the documents in front of it twice and checks the other documents.
* The content of a document stays available as long as its store serves it, which differs between the stores.
* The tool result of `c8__load_document` says that the content follows, also when the derived message after it holds
  the sentence of D4.
* An instance that does not track its documents keeps failing on an expired document.

## Follow-up

* **The mark in the agent instance history.** The history shows a marked document like any other document. Showing the
  mark needs a field in the history protocol and its rendering in Operate.
* **A message that announces unavailable documents.** A message at the end of the conversation would tell the model at
  once, not only when it looks at the document again. It is added when models turn out not to notice the sentence of D4.
