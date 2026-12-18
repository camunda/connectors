# Documents of gateway tool results in agent instances without the documents feature

* Deciders: Agentic AI Team
* Date: Dec 18, 2026

## Status

**Accepted**. Extends [ADR 004](004-document-handling-in-tool-call-results.md), [ADR 018](018-document-flow.md) and
[ADR 022](022-stored-form-of-documents.md), which stay as they are.

## Context and Problem Statement

[ADR 004](004-document-handling-in-tool-call-results.md) lets each gateway tool handler find the documents of the results
it manages (`GatewayToolHandler.extractDocuments`), with a generic walker for every other result.
[ADR 018](018-document-flow.md) gives an agent instance that does not track its documents the behavior of Camunda 8.10,
and [ADR 022](022-stored-form-of-documents.md) says that this walk stays until
[#10381](https://github.com/camunda/connectors/issues/10381) removes it together with the untracked path.

The untracked path does not go away:

* the v1 connectors create instances without the `documents` feature;
* a v2 element without `data.documents.references` has it off, because a missing value stays off
  ([ADR 024](024-document-references-by-default.md));
* a custom element template can set it to false.

So the walk stays, and the question is who owns it. The hook has three problems:

* Its contract depends on a mode of the instance that the handler cannot see. A handler cannot tell whether the agent
  calls it.
* `GatewayToolHandler` becomes an official extension point, and the hook would keep a legacy mode in it with no end date.
* It adds little. The traversal that the agent uses for an instance with the feature (`DocumentMarkerCodec`) finds
  every document that the connectors object mapper writes, also inside typed records. The MCP and A2A overrides differ
  only in that they leave out the documents nested in MCP object content and in A2A data parts, which was incidental, not
  a safety decision.

## Decision Drivers

* **One walk**: an instance with the feature and an instance without it find the documents of a result the same way.
* **A small extension point**: a handler returns content; it does not decide which instance modes find documents.
* **Module direction**: `connector-aiagent` never depends on the MCP and A2A modules
  ([ADR 015](015-split-agentic-ai-into-modules.md)).
* **Legacy behavior stays predictable**: an instance without the feature changes only where this decision says so.
* **No new trust in remote servers**: a remote server must not make the agent download a document from a place that it
  names.

## Considered Options

1. Keep `extractDocuments` as a legacy hook until the untracked path is retired.
2. Remove the hook. The agent finds the documents of every result with the traversal of `DocumentMarkerCodec`.
3. Narrow the traversal to the parts that the handlers return today.
4. Run the content check of [#10417](https://github.com/camunda/connectors/issues/10417) on the untracked path too.
5. Compare the old and the new walk at run time and report differences.

## Decision Outcome

Chosen option: **Option 2**. Option 1 never ends, because the untracked path never ends. Option 3 needs the MCP and A2A
types in `connector-aiagent`, which [ADR 015](015-split-agentic-ai-into-modules.md) forbids, or a seam that is a public
SPI again. Option 4 changes the behavior of the legacy path that [ADR 018](018-document-flow.md) keeps. Option 5 adds
code to the legacy path, and a Self-Managed installation does not report.

### One walk for both modes

`GatewayToolHandler.extractDocuments`, its overrides, the walker class that served as its default and the bean that
routed results to it are removed. The document handling of an instance without the feature finds the documents of a
process tool result, a runtime tool result and an event with `DocumentMarkerCodec`, in the same traversal that writes the
stored form for an instance with the feature (`mark`): at any depth, also inside a typed record, in order of appearance,
of every kind. The handler sets the content of a result with `transformToolCallResults`, and every `Document` that the
connectors object mapper writes for it is found. A document that occurs more than once in a result counts once.

### Camunda documents only for the result of a gateway tool

For a result of a tool that a gateway tool handler manages, the instance without the feature keeps only the Camunda
documents. An external or an inline reference there stays reference JSON in the result, with no tag, no content and no
download. Process tool results that no handler manages, runtime tool results and events keep accepting every kind, as
before.

The reason is who names the reference. The process names the references of its own tool results and events. A remote
server names the references in the result of an MCP or an A2A call, and an external reference would make the agent
download from a place that the server chooses. A Camunda reference that a remote server names is sent as content, like
the Camunda documents that the process names. Reading it needs the full reference, because the engine verifies the
content hash, so the server can only hand back references it already holds. The MCP and A2A client connectors do not
sanitize the references of a response: the runtime honors references in process data, and the host policy for external
documents guards the downloads.

### Changes for an instance without the feature

* A Camunda document in MCP object content, in an A2A data part or in the typed content of a custom handler is sent to
  the model as content, the same as a nested Camunda document of a process tool result already is. The content is not
  checked, as for every document of this path.
* A custom handler that returned documents with `extractDocuments` returns them in the content that it sets.
* Content that cannot be serialized as JSON, for example the result of a custom handler with a cyclic object graph or a
  getter that throws, fails the job when the documents are found, with the message "Failed to read the documents of the
  object" that an instance with the feature gives. The old walk skipped such a value, and the job failed later at the
  model conversion.
* The replacement contract of `DocumentMarkerCodec` ([ADR 022](022-stored-form-of-documents.md)) gets one entry:
  `documents` returns the documents that `mark` finds, in the same order.

An instance with the feature is not touched: its walk, its stored form and its content checks stay as
[ADR 022](022-stored-form-of-documents.md) decides them.

### Positive Consequences

* One traversal decides what a document is, for both modes. A document in typed content is no longer missed on one mode
  and found on the other.
* The handler interface has no mode-dependent method, and the legacy mode adds no extension point.
* The legacy path keeps its wire format and its acceptance of external references for results that the process names.

### Negative Consequences

* Documents in MCP object content and in A2A data parts reach the model of an instance without the feature, which they
  did not before. The release notes record the change.
* A handler author who relied on `extractDocuments` to hide a document from the model must not put it in the content.
* `GatewayToolHandler` and `DocumentMarkerCodec` are replaced or extended by third parties, so the removal is recorded in
  the breaking changes of Camunda 8.11.

## Follow-up

* **A reference of another kind from a remote server on an instance with the feature.** The job of such an instance fails
  with `UNSUPPORTED_DOCUMENT_REFERENCE` when a remote server returns an external or an inline reference. This predates this
  decision and stays; the connectors do not filter the response. It needs its own decision.
