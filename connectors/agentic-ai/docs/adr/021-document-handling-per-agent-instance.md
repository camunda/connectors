# Document handling per agent instance

* Deciders: Agentic AI Team
* Date: Nov 30, 2026

## Status

**Accepted**. Extends [ADR 018](018-document-flow.md), which stays as it is. Extended by
[ADR 022](022-stored-form-of-documents.md), which decides the stored form of documents.

Note: [ADR 027](027-runtime-tool-context.md#d5-the-features-are-the-one-gate) removes `AgentContext.tracksDocuments()`.
The fact is the `documents` feature, read with `AgentContext.supports(AgentFeatures.DOCUMENTS)`.

## Context and Problem Statement

[ADR 018](018-document-flow.md) gives each agent instance a document setting, the `documents` feature: an instance
tracks its documents or it does not. ADR 018 lets each step that treats documents decide on the setting itself. The
implementation spread the decision:

* Several steps matched the setting, each in its own way, and a helper on the agent context decided which tools the
  model may be offered.
* A document entered the conversation through four paths (user prompt, event, process tool result, runtime tool
  result). Each path checked the documents and built the agent documents itself.
* A tool with a document parameter on an instance that does not track its documents failed in two places with two
  messages, and with the error code of a misplaced `document` type.

A reader has to visit every step to learn what the setting does, and a new path can forget a check.

## Decision Drivers

* **One owner per decision**: what the setting changes is decided in one place.
* **No mode checks in the steps**: a step does its work and asks the owner where the setting matters.
* **One entry for documents**: every way a document enters the conversation takes the same step.
* **Clear failures**: each failure that the process data or the configuration of the agent causes has its own error
  code, also when it is raised outside the request handler.
* **Package direction**: `aiagent.agent` depends on `aiagent.agentinstance`, never the other way.

## Considered Options

1. Keep a sealed mode type in the model and match it in each step (ADR 018 as implemented).
2. A document handling: a strategy per setting, resolved once per job, that the steps call.
3. The handling as part of the agent context or the execution context.

## Decision Outcome

Chosen option: **Option 2**. Option 1 keeps the decision in every step. Option 3 puts behavior that is built from
Spring beans into a persisted or transient model type.

### The document handling

`DocumentHandling` is the behavior of the document setting of an agent instance, with one implementation for an
instance that tracks its documents and one for an instance that does not. The request handler resolves it once per
job (`DocumentHandlingResolver`) and hands it to the steps. A step calls the handling and never reads the setting.

The handling is sealed: its interface still uses internal types of the loop, so it is no extension point. The beans
it is built from are the extension points.

### The fact and its readers in the core

`AgentContext.tracksDocuments()` is the fact: the `documents` feature, fixed when the instance is created. Two places
of the core read it:

* the resolver of the document handling, for the loop;
* `HistoryDocuments`, for the agent instance history. The history cannot take the handling, because
  `aiagent.agentinstance` must not depend on `aiagent.agent`.

The fact stays a boolean. A feature is a flag, so a third mode needs a new model of the setting anyway, and a mode type
in the model next to the handling would be a second concept for the same thing.

### One ingest step

Every way a document enters the conversation of an instance that tracks its documents ingests the documents with
`AgentDocument.ingest`: the user prompt, an event, the result of a process tool call (also a cancelled one) and the
result of a runtime tool call. The step rejects a document that is not a Camunda document and gives one agent document
per document, at its first occurrence. The registry keeps the check for two different documents with the same id.

### Offered tools are checked once

Before the model is called, the handling checks every tool offered to the model, tools of the process and enabled
runtime tools. An instance that does not track its documents fails the job for a tool with a document parameter, with
the error code `DOCUMENT_PARAMETER_NOT_SUPPORTED`. `DOCUMENT_PARAMETER_SCHEMA_INVALID` stays for a `document` type at a
place where no document parameter can sit.

### Document exceptions carry their codes

A document id collision and a document that is not a Camunda document fail the job with their own error codes
(`DOCUMENT_ID_COLLISION`, `UNSUPPORTED_DOCUMENT_REFERENCE`) wherever they are raised.

### Corrections to ADR 018

* The agent does not check a limit of the broker before it completes the job (driver *No opaque failures*).
* A job that runs again gives the same document ids for the same documents. A runtime tool that creates a document on
  each run gives it a new id.
* The history shows a document of a message as a document block, with the Camunda document reference.
* An instance that does not track its documents fails the job for a tool with a document parameter with
  `DOCUMENT_PARAMETER_NOT_SUPPORTED`, not with `DOCUMENT_PARAMETER_SCHEMA_INVALID`.
* The model type with the variants `Untracked` and `Tracked` is gone: `AgentContext.tracksDocuments()` is the fact and
  `DocumentHandling` the behavior.

### Positive Consequences

* What the setting changes is in one type, with one implementation per setting.
* The steps have no mode checks, and a new entry path for documents takes the ingest step.
* One check and one error code for document parameters on an instance that does not track its documents.

### Negative Consequences

* The interface of the handling uses types of the loop, so the handling lives in `aiagent.agent` and is sealed.
* The history reads the fact itself.
* The resolver is a replaceable bean, but a replacement can only hand out the two built-in handlings.

## Follow-up

* **The stored form of documents.** It is decided separately, together with the interface of the handling that
  follows from it.
* **Effects of runtime tools.** A runtime tool with document effects on an instance that does not track its documents
  fails only after it ran. A declaration of effects in the runtime tool SPI allows a check before the call.
