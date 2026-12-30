# Gateway tools and extension points

<!-- docs-lint: allow-names MyFilesystem: example gateway tool name -->

## Gateway Tool Pattern

The Gateway Tool Pattern is the extensibility mechanism that allows the AI Agent to integrate with external tool providers that expose **multiple tools behind a single BPMN element**. MCP and A2A are both implementations of this pattern.

For MCP integration details, see [`mcp-gateway-tool.md`](../../aiagent-mcp-integration/docs/mcp-gateway-tool.md).
For A2A integration details, see [`a2a-gateway-tool.md`](../../aiagent-a2a-integration/docs/a2a-gateway-tool.md).

### Core Concept

A regular tool in the ad-hoc sub-process is a 1:1 mapping: one BPMN element = one tool the LLM can call. A **gateway tool** breaks this: one BPMN element = a **gateway** to many tools that are discovered at runtime.

For example, an MCP Client element "MyFilesystem" might expose `readFile`, `writeFile`, and `listDirectory`. The LLM sees three separate tools, but the BPMN only has one element.

### Architecture

```
┌──────────────────────────────────────────────────────────────────────┐
│ Tool Schema Resolution (AdHocToolsSchemaResolverImpl)                │
│                                                                      │
│  adHocSubProcessElements → for each element:                         │
│    1. Check GatewayToolDefinitionResolvers                           │
│       - McpClientGatewayToolDefinitionResolver (type = "mcpClient")  │
│       - A2aGatewayToolDefinitionResolver (type = "a2aClient")        │
│    2. If match → GatewayToolDefinition (not a regular tool)          │
│    3. If no match → ToolDefinition (regular tool with JSON schema)   │
│                                                                      │
│  Result: AdHocToolsSchemaResponse {                                  │
│    toolDefinitions: [...],          // regular tools                 │
│    gatewayToolDefinitions: [...]    // gateway tools needing discovery│
│  }                                                                   │
└──────────────────────────────────────────────────────────────────────┘
```

### Gateway Detection

Gateway elements are identified via BPMN **extension properties**. The element template sets:

```
extensionProperties = {
  @ExtensionProperty(
    name = "io.camunda.agenticai.gateway.type",   // GatewayToolConstants.GATEWAY_TYPE_EXTENSION
    value = "mcpClient",                            // or "a2aClient"
    condition = @PropertyCondition(property = "data.connectorMode.type", equals = "aiAgentTool"))
}
```

`TypePropertyBasedGatewayToolDefinitionResolver` checks each element's properties for a matching `io.camunda.agenticai.gateway.type` value. Both `McpClientGatewayToolDefinitionResolver` and `A2aGatewayToolDefinitionResolver` extend this base class.

### Gateway Tool Handler Interface

`GatewayToolHandler` is the core interface that each gateway type implements:

- `GatewayToolHandler#type` names the gateway type (for example `mcpClient` or `a2aClient`).
  `GatewayToolHandler#handleToolDiscoveryResults` returns each discovered tool as a `DiscoveredGatewayTool` with the
  BPMN element id that it comes from. The registry stores each definition with `metadata.gateway`, the type of the
  handler and the element id (`GatewayToolMetadata#toToolMetadata`), so a handler cannot forget it or name another
  type, and `ToolDefinition#gateway` reads it. The registry resolves the handler and the element of a tool from
  that metadata only: a tool name says nothing about its owner, and a tool of the process that is named like a gateway
  tool stays a tool of the process. A handler also finds its own calls in `GatewayToolCallTransformer#transformToolCalls`
  with the metadata of `AgentContext#toolDefinition`. The handler has no method that recognizes a tool by its name.
- Name to element id: `GatewayToolHandler#elementIdFromToolName` returns no element id by default. Agents started
  before 8.11 stored the tool definitions of a gateway without the metadata. On every job, right after the agent loads its
  stored context, `GatewayToolHandlerRegistry#withMissingGatewayMetadata` asks each handler about each stored definition that
  has no `metadata.gateway` and whose name is not the element id of a tool of the process, and writes the metadata of the
  one handler that returns an element id. The built-in MCP and A2A handlers implement it with their name prefixes. A custom
  handler implements it only when agents started before 8.11 use it. The agent fails the job with
  `GATEWAY_TOOL_OWNER_NOT_FOUND` when more than one handler returns an element id for a stored definition, or when no
  handler does and the job runs on the stored process definition. On a job of another process definition (a process
  instance migration), a definition that no handler claims stays as it is, and the migration check reports the missing
  tool. A context without such definitions calls no handler.
- State: the state of a handler is the entry `properties[type()]` of `AgentContext#properties`, a map, and only the
  agent writes it, from values that the handler returns. Every returned value is the whole new entry, and the agent
  replaces the entry with it ([Agent Context Properties](#agent-context-properties)).
- Discovery: `GatewayToolHandler#initiateToolDiscovery` returns a `GatewayToolDiscoveryInitiationResult` with the
  state of the handler, a map or null, and the discovery tool calls. A map, also an empty one, replaces the
  entry, null keeps the entry as it is, and a handler cannot write another key.
  `GatewayToolHandlerRegistry#initiateToolDiscovery` writes the state of each handler under its type.
  `GatewayToolHandler#allToolDiscoveryResultsPresent` and `GatewayToolHandler#handlesToolDiscoveryResult`
  match the results, and `GatewayToolHandler#handleToolDiscoveryResults` turns them into discovered tools.
- Upgrade of stored state: `GatewayToolHandler#upgradeStoredState` returns no state by default. Agents started before
  8.11 stored the state of the MCP and A2A handlers under other keys. On every job, right after the agent loads its
  stored context and before anything reads it, `GatewayToolHandlerRegistry#withUpgradedHandlerStates` asks each
  handler whose entry `properties[type()]` is missing. The handler returns a `StoredStateUpgrade`, the new state and the
  keys that it replaces; the agent asks every handler with the context as stored, removes the keys of all upgrades
  and then writes each state under its `type()`. A context whose handlers
  all have their entry, or return nothing, stays unchanged. A custom handler implements the method only when agents
  started with an earlier version of the handler use it. No lookup calls it.
- Migration: `GatewayToolHandler#resolveUpdatedGatewayToolDefinitions` compares the gateway tool definitions
  with the ones stored on the agent context.
- Turn admission: `GatewayToolHandler#admitTurnToolCalls` rejects calls of the tools of the handler for a reason that
  only shows across the calls of one assistant message, such as two calls that must not run together. It returns a
  `ToolCallRejection` (call id and reason) for each call to reject, and an empty list, the default, admits every call.
  The agent asks right after it has admitted each call of the
  message on its own (`ToolCallAdmission`), and asks a handler only when the message has a call of its tools that has no
  rejection yet; the handler gets exactly these calls, in call order, and never sees a call that another check
  rejected, so it cannot replace that rejection. An entry for a call that the handler did not get is ignored. The
  rejection is stored with the call like the other rejections: the call is never carried out, and the text is its
  tool call result for the model. The decision is made once, when the model answers.
- Turn state: `GatewayToolHandler#updatedStateAfterTurn` returns the whole new value of the entry `properties[type()]`
  in `AgentContext#properties`, a map, the key being the `GatewayToolHandler#type` of the handler, or empty to keep the
  entry; it changes nothing by default. The agent replaces the entry with the returned map and never merges it, so a
  handler that changes one field starts from its current entry (`agentContext.properties().get(type())`) and returns it
  with the change. A handler touches only this entry: the registry writes the value under that key and
  nothing else. The agent asks when the process results of a turn are complete, or the missing ones are cancelled because an event interrupts
  the turn, and only when at least one result belongs to the handler. The handler gets the results of its own tools,
  after `transformToolCallResults`, in the order of the tool calls, without cancelled results, without the results of
  rejected calls and without runtime tool results. The agent writes the new value together with the documents of the
  results (`TurnInput#agentContextWithDocuments`), nothing is written before, and a job that only waits for more results
  changes nothing. The inputs are the stored agent context, which holds the state before the turn, and the results,
  which come from the job variables, so a job that runs again for the same turn (after a failure or a retry) asks again
  with the same inputs. A handler gives the same answer then only if the method is a function of its arguments: it reads
  no clock, counter or other state outside them. The `completedAt` of a result that the engine did not time-stamp is the
  time when the job reads it, so a state derived from it differs between two jobs.
- Documents: a handler extracts no documents. The agent finds every `Document` in the
  content that `GatewayToolHandler#transformToolCallResults` sets, at any depth and also inside a typed record, in every
  field that Jackson writes; a document in a field that Jackson skips, such as one marked `@JsonIgnore`, is not found ([Document extraction from tool call results](#document-extraction-from-tool-call-results)).
- `GatewayToolCallTransformer#transformToolCalls` maps the tool calls of the LLM to the gateway element, and
  `GatewayToolCallTransformer#transformToolCallResults` maps the results back to the tool names of the LLM.

`GatewayToolHandler#transformToolCallResults` returns one result for each input result, in the same order. It returns
the results that the handler does not manage unchanged. Each result that it manages keeps the `id` of the input
result and sets the `name` and the `content`. The built-in handlers derive it from the input result. The handler does
not need to copy the `completedAt`, the `error` flag, the `properties` or the `elementId`. The non-null ids of the
input results must be unique. For each returned result whose `id` matches an input result, the registry fills the values
that the handlers left out (`ToolCallResult#withMissingValuesFrom`): the `completedAt` of the input result when the
returned result has none, the `error` flag when the input result is flagged, and the `properties` of the input
result, with the entries of the returned result winning on the same key. The
registry fills a missing `elementId` from the gateway metadata of the tool definition of the `name`, and with the `name`
itself when no gateway manages the tool.

### Gateway Tool Handler Registry

`GatewayToolHandlerRegistryImpl` wraps multiple `GatewayToolHandler` instances and distributes operations:

- **Missing gateway metadata**: Writes `metadata.gateway` into the stored definitions of agents started before
  8.11, from the one handler that claims the tool name; no other operation asks a handler by tool name
- **Discovery initiation**: Iterates all handlers, collects discovery tool calls, merges agent context updates
- **Discovery result check**: All handlers must report all results present
- **Discovery result processing**: Groups results by handler type, writes the gateway metadata of the handler into each
  discovered tool definition and merges the definitions into the agent context
- **Turn admission**: Groups the calls of an assistant message by the handler that the gateway metadata of the tool
  definition of the call names, and asks each handler that owns at least one call with the calls it owns; keeps only the
  rejections for these calls
- **Turn state**: Groups the arrived process results of a turn the same way, asks each handler that owns at least one
  result with the results it owns, and returns the whole new entries by the `type` of the handler, which is the only key
  a handler can change
- **Tool call transformation**: Chains through all handlers (each transforms its own tool calls, passes others through)
- **Tool call result transformation**: Same chaining for results, then fills the `completedAt` and the `properties`
  that the handlers left out from the input result, and fills a missing `elementId`

### Discovery Flow (State Machine Integration)

The discovery flow integrates with the agent state machine from [`agent-state-machine.md`](../../connector-aiagent/docs/agent-state-machine.md):

```
INITIALIZING
  ├─ AdHocToolsSchemaResolver → identifies gateway elements
  ├─ GatewayToolHandlerRegistry.initiateToolDiscovery()
  │   ├─ MCP handler: creates ToolCall("MCP_toolsList_<elementId>", "<elementId>", {method: "tools/list"})
  │   └─ A2A handler: creates ToolCall("A2A_fetchAgentCard_<elementId>", "<elementId>", {operation: "fetchAgentCard"})
  │
  ├─ If discovery calls exist:
  │   └─ Return AgentResponseInitializationResult with tool calls
  │      State → TOOL_DISCOVERY
  │      Job completed with: activateElement for each discovery call
  │
  └─ If no discovery calls:
      └─ State → READY (proceed normally)

TOOL_DISCOVERY
  ├─ Tool results arrive (e.g., MCP listTools response, A2A agent card)
  ├─ GatewayToolHandlerRegistry.allToolDiscoveryResultsPresent()
  │   ├─ Not all present → DeferConversation (no-op completion)
  │   └─ All present:
  │       ├─ GatewayToolHandlerRegistry.handleToolDiscoveryResults()
  │       │   ├─ MCP: each tool from listTools → ToolDefinition("MCP_<elementId>___<mcpToolName>")
  │       │   └─ A2A: agent card → single ToolDefinition("A2A_<elementId>")
  │       ├─ Merge into agentContext.toolDefinitions
  │       └─ State → READY
```

### Tool Call Name Transformation

The gateway pattern uses namespaced tool names to maintain uniqueness:

**LLM sees** (fully qualified): `MCP_MyFilesystem___readFile`
**Process sees** (element activation): `MyFilesystem` with variables `{toolCall: {method: "tools/call", params: {name: "readFile", arguments: {...}}}}`

This mapping happens in `transformToolCalls()` (LLM → process) and `transformToolCallResults()` (process → LLM).

### Agent Context Properties

Each gateway handler keeps its state in one entry of `AgentContext.properties`, under its `GatewayToolHandler#type`:

- MCP: `properties.mcpClient = {"elementIds": ["elementId1", "elementId2"]}`, the MCP client element IDs
- A2A: `properties.a2aClient = {"elementIds": ["elementId1", "elementId2"]}`, the A2A client element IDs

They are used during discovery checking and tool call result transformation, and written when the discovery starts. Agents
started before 8.11 stored these ids under `properties.mcpClients` and `properties.a2aClients`; the
[upgrade of stored state](#gateway-tool-handler-interface) moves them. A handler returns its state from
`GatewayToolHandler#initiateToolDiscovery` and `GatewayToolHandler#updatedStateAfterTurn`, always as the whole new
entry.

### Documents and Gateway Tools

A gateway handler that defines its tools itself can declare document parameters with
`AgentDocumentHandle.schema(...)` in the definitions it returns from `handleToolDiscoveryResults`; they are stored as
they are. `transformToolCalls()` receives the Camunda document references in place of the handles. A call with an invalid
document value gets an error result and never reaches the handler. The MCP and A2A handlers declare no document
parameters: the remote side defines their schemas.

The agent checks the arguments of every call of a gateway tool against the input schema of its definition, before
`transformToolCalls()`. A call that breaks the schema gets an error result and never reaches the handler, and a handler
cannot skip the check. The input schemas in the definitions that `handleToolDiscoveryResults` returns must compile: no
`$ref` to a resource outside the schema, a known `$schema`, a `pattern` that the Java regular expression engine
accepts, and no `$ref` that refers to the schema itself without descending into the arguments. Otherwise the job fails with `TOOL_INPUT_SCHEMA_INVALID` when the model calls the tool.

### Document Extraction from Tool Call Results

Tool call results may contain Camunda `Document` instances — at the root, nested in maps/lists, or
embedded inside typed gateway responses (e.g. `McpDocumentContent`, A2A artifacts). The agent extracts those documents, and
what it does with them depends on the agent instance. For an instance with the `documents` feature the documents are
references in the conversation: the agent registers them in the agent documents of the `agentContext`, and the tool
result shows each document as its handle, a small JSON object, not its content. The stored conversation holds each
document as its marker (`AgentDocumentMarker`, `{"type":"camunda.agenticai.documentMarker","id":"doc_…"}`) at its place
in the data, and the agent documents hold the references ([ADR 022](../adr/022-stored-form-of-documents.md)). One walk
writes the stored form, `DocumentMarkerCodec.mark`: the document handling of the instance (`TrackedDocumentHandling`)
calls it once per item when it arrives, and it finds every document at any depth and also inside a typed record,
whatever gateway tool handler manages the result. It finds the documents in the fields that Jackson writes: a document in
a field that Jackson skips, such as one marked `@JsonIgnore`, is not found. The same holds for the result of a runtime tool and for the content of
an event. `mark` ingests the documents in one step, `AgentDocument.ingest`, before it writes a marker: the step rejects a
document that is not a Camunda document and gives the agent documents to register, with their origin. An incoming object
whose `type` is reserved (`camunda.agenticai.documentMarker` or `camunda.agenticai.literal`) is wrapped in a literal
(`ReservedTypeLiteral`), so data that looks like a marker reaches the model unchanged and registers nothing; the fields
of the wrapped object are marked like any other data. `DocumentMarkerCodec.render` turns the stored form back into
handles for the model and the history. `DocumentMarkerCodec` is a replaceable bean; [ADR
022](../adr/022-stored-form-of-documents.md) names the contracts a replacement keeps. An instance without the feature keeps the
behavior of [ADR-004](../adr/004-document-handling-in-tool-call-results.md): the documents go into a synthetic follow-up
`UserMessage` with native `DocumentContent` blocks so LLMs can interpret them. Design rationale:
[ADR 018](../adr/018-document-flow.md), which extends [ADR 004](../adr/004-document-handling-in-tool-call-results.md).
The documents of the result of a runtime tool ([Add a runtime tool](#add-a-runtime-tool)), in a batch of local tool calls only or in a mixed one, are collected from its
content with `DocumentMarkerCodec.mark` for an instance with the feature and with `DocumentMarkerCodec.documents` for one
without it
(`DocumentHandling.runtimeToolCallEntry`, which `LocalToolCallExecutor` calls), and are handled the same way. They are returned
after all calls of the message ran, in the order of the calls and together with the documents of the process results, in the
`TurnInput` that `ToolCallResultsInputBuilder` builds, which the composer and the request handler's rounds of local tool call
results share, and `TurnInput.agentContextWithDocuments` registers them; the result of a call that failed has none. The same builder applies the effects of the
results (below) and checks that each effect names a document the agent knows when the batch starts or the result returns.

**The handle.** `{"type":"camunda.agenticai.documentHandle","id":"doc_0123456789ab","fileName":"a.pdf","contentType":"application/pdf","size":123}`,
the keys in the order `type`, `id`, `fileName`, `contentType`, `size`, written as compact JSON by Jackson from the
record `AgentDocumentHandle` (`aiagent.model.document`, `AgentDocumentHandle.TYPE` is the `type`). `fileName`, `contentType` and
`size` are omitted when null or blank; `size` is a JSON number. `AgentDocumentHandle.of(agentDocuments, id)` builds it from the agent document of
the id, and `DocumentMarkerCodec.text(handle)` and `tree(handle)` render it as text or as an object node, with the object
mapper of the connectors: the file name, content type and size are read from its reference, never by reading
the document, and an id the agent does not know is rendered as `{"type":"camunda.agenticai.documentHandle","id":"doc_…"}`.
`fileName` is the Camunda metadata file name; it is omitted when it
equals the Camunda document id of the reference (what a document stored without a name gets). `contentType` comes from
the Camunda metadata. `size` is the number of bytes, present for a Camunda document whose reference
metadata carries one. A store id, a content hash and the origin of the document are never part of the handle; the
message it sits in shows where the document came from. The model never needs to write `fileName`, `contentType` or `size`;
they are information for the model. A marker that is the whole object of a block, such as a user prompt document or a
tool result that is a document, becomes the handle as a text block, and a marker nested in an object becomes the handle
object at the place of the document.

The id is `doc_` followed by the first 12 lowercase hex characters of the SHA-256 of the identity key of the document
(`AgentDocumentId.of`). The identity is `camunda`, the store id and the document id. It is hashed as the concatenation of
its parts, each as a 4-byte big-endian length and its UTF-8 bytes. The content hash and the metadata are not part of it,
so the same document always gets the same id. An absent part is hashed as such, never as the text `null`. The id never
exposes a store id or the id of the document in its store.

**Loading content: `c8__load_document`.** The model calls the tool with the handle of a document (`document`). Every agent
instance with the `documents` feature offers it. The tool returns the effect `AddDocumentContent`
(`ToolCallEffect.addDocumentContent`) and the text `The content of the document follows.` A missing or unknown id gives
an error result.

After all calls of the message ran, `ToolCallResultsInputBuilder` applies the effects in call order.
Every request for the content of a document adds the content. The agent does not check earlier turns. The builder
appends the marker of each requested document with the delivery `content` to the tool result of the request
(`AgentDocumentMarker.content`), which the model reads as the handle of the document. Where the content goes is
decided when the model is called (`DocumentExpander`): the expansion adds one user message after the tool results, a
derived message that is never stored, with the preamble
`Content of the documents from the tool results above (added by the system):` and the handle and the content of each
requested document, once, in the order of the first request. The agent does not check the type or the size of the
content. The derived message follows the tool results while they are in the context window. A document parameter never
adds content.

**Returning documents: `c8__return_document`.** The model calls the tool once per document with `key`, `document` (a
handle) and an optional `description`. The tool returns the effect `SelectResponseDocument`
(`ToolCallEffect.selectResponseDocument`). An invalid key, a missing parameter or an unknown document gives an error result.
`ToolCallResultsInputBuilder.toolCallResultsInput` returns the selections in call order in `TurnInput.responseDocuments()`, and the
caller adds them to `AgentContext.responseDocuments` with `TurnInput.agentContextWithDocuments`. The builder fails the job for a selection
of a document that the agent does not know when the batch starts and that the result does not return. A key that is
already used replaces its selection. The selections stay for the lifetime of the agent instance, so every final response carries all of them as `responseDocuments`
([Response Handling](../../connector-aiagent/docs/response-handling.md#agentresponsehandlerimpl)). A sub-process agent
shows them as `agent.responseDocuments.<key>.document`.

Every agent instance with the `documents` feature offers `c8__load_document` and `c8__return_document`. The
hidden property `data.documents.references` (`=true` in the v2 templates, set by the template and not visible in the
Modeler) decides the feature of a new instance: with it off, the instance has neither tool. Only a custom element template
turns it off, and a missing value is off ([ADR 018](../adr/018-document-flow.md#document-references-per-agent),
[ADR 024](../adr/024-document-references-by-default.md)).

**The user prompt.** The documents of the user prompt are references with the delivery of the dropdown *Document delivery*
in the User prompt group (`data.documents.userPromptDelivery`, [ADR 018](../adr/018-document-flow.md#delivery-reference-by-default-content-by-request-or-opt-in)).
With the delivery `content` the content of every document goes out with the prompt, with no size limit and no type
check, and a document the provider cannot read fails the model call. Documents of events stay references, and so do
those of the MCP and A2A gateway tools.
In an instance without the `documents` feature every document, also those of the user prompt, events and tool results,
is added as content, except an external or an inline document in the result of a tool that a gateway tool handler
manages, which stays reference JSON.

**Only Camunda documents.** An instance with the `documents` feature accepts only Camunda documents
(`AgentDocument.isSupported`). A document with an external reference (a URL) or an inline reference (the content is in the
reference) fails the job with the error code `UNSUPPORTED_DOCUMENT_REFERENCE` ([Error Codes](../../connector-aiagent/docs/error-codes.md)) wherever it enters the conversation: in
the user prompt, in the result of a tool (at the root or nested at any depth in an object, also the result of a runtime
tool) and in an event. The agent checks on entry, before it registers or stores a document, so the agent documents, the
persisted messages, the expansion and the history never hold such a document. The message names the kind of the document
and the place, never a file name or a URL:

- `Only Camunda documents can be passed to the AI Agent, but the user prompt contains an external document.`
- `Only Camunda documents can be passed to the AI Agent, but the result of the tool 'getReport' contains an inline document.`
  (`the result of a tool` when the result has no tool name)
- `Only Camunda documents can be passed to the AI Agent, but an event contains an external document.`

A tool result and an event cannot change, so the incident repeats on each retry until the process passes a Camunda
document. The reason is in [ADR 018](../adr/018-document-flow.md).

**Instances without the `documents` feature.** An agent instance created before the feature (no `features` in its
`agentContext`) or created by a v1 connector (`AgentTaskV1Function`, `AgentSubProcessV1Function`, which give a new
instance no feature) keeps the document handling of Camunda 8.10:

- A user prompt document is a bare `DocumentContent`. The documents of tool results and events go into a synthetic
  user message with a preamble, also an external or an inline document. In the result of a tool that a gateway tool
  handler manages, only the Camunda documents go in (see below). The message holds per document the tag in the older attribute format
  (`DocumentReferenceXmlTag`: `toolName`, `toolCallId`, `documentId`, `storeId`, `contentType`, `fileName`, or `url`
  and `name` for an external document) and the `DocumentContent`, as in ADR-004. Nothing is registered.
- `documents` and `responseDocuments` stay empty and the response has no `responseDocuments`; the expander expands nothing, and a `Document` in a tool result renders as its reference JSON.
- Without the `runtimeTools` feature there are no runtime tools (`c8__load_document` and `c8__return_document` included), no mixed-batch handling and no tool name check ([Add a runtime tool](#add-a-runtime-tool)).
- With the `runtimeTools` feature (a new instance with document references off), the built-in document tools are not enabled; other runtime tools are offered when they are enabled.
- No tool takes a document: a tool of the process with the type `document` fails the job with
  `DOCUMENT_PARAMETER_NOT_SUPPORTED` when the tools of a job are assembled, before the model is called, and so does an
  enabled runtime tool with a document parameter (`DocumentHandling.requireSupportedDocumentParameters`). An instance
  keeps its features, so
  turning document references on helps only new instances; a running instance needs a process version without the type `document`
  ([Document parameters](../../connector-aiagent/docs/document-parameters.md)).
- The history reports the messages as stored.

`LegacyDocumentConversationTest` pins this behavior with a conversation persisted by Camunda 8.10.

**Limits.** A document that expires in its store is not noticed by the agent. Documents named only in the content of an
evicted assistant message are not tracked, and handles the model writes in the final text are not interpreted. A
content type is not sniffed from the bytes for documents of unknown type. The follow-ups that close these limits are
listed in [ADR 018](../adr/018-document-flow.md).

Only for an instance without the `documents` feature, the document handling of the instance
(`UntrackedDocumentHandling`) finds the documents of each process tool call result, also a cancelled one, of each
runtime tool result and of each event, before `ToolCallResultsInputBuilder` builds the `ToolCallResultMessage`. No
gateway tool handler takes part. For each block of the content, the document of a `DocumentContent` block counts, and
`DocumentMarkerCodec.documents` finds the documents in an `ObjectContent` block: at any depth and also inside a typed
record, of every kind, in order of appearance, as `DocumentMarkerCodec.mark` finds them for an instance with the
feature. It ingests nothing and rejects no document. A document that occurs more than once counts once, by its
reference, at its first occurrence. A `DocumentMarkerCodec` replacement therefore keeps `documents` returning the
documents that `mark` finds, in the same order ([ADR 030](../adr/030-documents-of-gateway-tool-results-without-the-feature.md)).

For the result of a tool that a gateway tool handler manages
(`GatewayToolHandlerRegistry.handlerForToolDefinition` finds the handler of the tool definition), the instance keeps only the
Camunda documents. A document with an external or an inline reference stays reference JSON in the result, without a
tag, without content and without a download: a remote server names it, not the process. The process tool results that no
handler manages, the runtime tool results and the events keep every kind. The Camunda documents that a remote server
names are sent as content, like the documents that the process names; reading one needs the full reference, so a
server can only name a document it holds a reference to.

```
UntrackedDocumentHandling (process result, runtime result, event)
  ├─ for each DocumentContent block → its document
  ├─ for each ObjectContent block   → DocumentMarkerCodec.documents(content)
  ├─ drops duplicates by Document.reference(), the first occurrence wins
  └─ process result of a tool that a gateway tool handler manages → keeps the Camunda documents only
```

## Extension Points

Where to start for each SPI from [I4](../design-guidelines.md#architectural-invariants). The pattern is always the
same: implement the interface, copy the nearest existing implementation, and register a Spring bean.
This section points at code rather than transcribing the steps, so it cannot drift; read the named
reference implementation and its wiring for the current exact procedure, and respect the invariants in
[Architectural invariants](../design-guidelines.md#architectural-invariants).

### Add an LLM provider

**The SPI.** Implement `ChatModelFactory` (`supports(ChatModelConfiguration)` /
`create(ChatModelConfiguration)`) and register it as a Spring bean; `ChatModelRegistryImpl`
auto-collects every `ChatModelFactory` bean and routes each request to the one whose `supports`
returns true ([`chat-model-spi.md`](../../aiagent-api/docs/chat-model-spi.md#the-chatmodel-provider-spi-adr-009)).
A factory that creates an HTTP client MUST apply the configured proxy support, see the same document.

**Native providers (v2).** A provider is a `ChatModelFactory` bean plus a `ChatModel`. Implement both
with your own `ChatModelConfiguration` type from `request/v2`. Reference implementation:
`AnthropicChatModelFactory` (`aiagent/chatmodel/provider/anthropic`) with
`AnthropicChatModelConfiguration`; the other native providers under `aiagent/chatmodel/provider/**`
follow the same shape and are registered by `AgenticAiNativeProvidersConfiguration`. See
[`chat-model.md`](../../connector-aiagent/docs/chat-model.md) and
[`native-providers.md`](../../connector-aiagent/docs/native-providers.md).

**Custom providers.** A v2 provider without a built-in factory falls through to
`CustomProviderConfiguration` (`request/v2`, discriminator `custom`, Self-Managed/Hybrid only): it
carries a user-chosen `providerType` (dispatch discriminator), a dedicated `model` field (so
agent-instance reporting works without digging it out of opaque config), and an opaque `parameters` map
understood only by your factory. No built-in factory ever matches `CustomProviderConfiguration`, so the
registry fails with the ordinary "no factory registered" error until you register one.

**LangChain4j bridge.** `LangChain4JChatModel` is the entry point for a
custom `ChatModelFactory` that builds a LangChain4j model for its own configuration type. The property
`camunda.connector.agenticai.aiagent.langchain4j.enabled` loads the bridge beans. No vendor factory ships with it, see
[`langchain4j-chat-model.md`](../../connector-aiagent/docs/langchain4j-chat-model.md). Only
`aiagent/chatmodel/provider/langchain4j/**` may import `dev.langchain4j.*` (invariant I1).

Every new v2 provider backend must follow three conventions, regardless of provider:

- **Backend-subtype wrapping.** A backend is a sealed interface with one `@TemplateSubType` per
  variant, discriminated by a `type` property (see `AnthropicChatModelConfiguration.AnthropicBackend`).
  The template generator only validates property-id uniqueness across the whole template, not per
  discriminator subtype, so two subtypes with a same-named field (e.g. both an `apiKey`) collide even
  though only one is ever active. Fix: wrap each subtype's fields inside a single container field
  uniquely named for that subtype (e.g. `anthropic`, `custom`) — the generator derives the id-path
  prefix from the Java field name, making the subtree collision-proof with no per-leaf `id=` overrides.
  Extract each subtype's discriminator string into a `public static final String` constant on its own
  record, and reference it from the `@TemplateSubType` id, `@JsonSubTypes.Type` name, `type()`, and the
  discriminator's `defaultValue`.
- **Provider-namespaced metadata.** Provider-specific data a converter attaches outside a domain
  object's mapped fields — on a content block's `metadata` ([`data-model.md`](../../aiagent-model/docs/data-model.md#toolcallresultcontent-persisted-tool-call-result-content)) or on
  `message.AssistantMessage#metadata()` — must nest under a single provider key, never as top-level entries.
- **Stamping `message.AssistantMessage#metadata()`.** Build it through
  `AssistantMessageMetadata.withDefaults(providerMetadata)` (`aiagent/util`), passing only your own
  provider-namespaced entries (or `Map.of()`); it adds the common `timestamp` entry. Never call
  `AssistantMessage.builder().metadata(...)` with a raw map directly.

Provider-specific converter/configuration decisions live in [`native-providers.md`](../../connector-aiagent/docs/native-providers.md),
one section per provider, rather than here.

### Add a `SystemPromptContributor`

Implement `SystemPromptContributor` (see [`system-prompt-contributor.md`](../../aiagent-api/docs/system-prompt-contributor.md#systempromptcontributor-interface)).
`SystemPromptComposerImpl` auto-collects every contributor bean and orders them by `getOrder()`.
Reference implementation: `A2aSystemPromptContributor`.

### Add a `ConversationStore`

Implement `ConversationStore`, `ConversationSession`, and `ConversationContext`, following the
write-ahead, pointer-based storage contract in [`conversation-store-spi.md`](../../aiagent-api/docs/conversation-store-spi.md#storage-contract) (invariant I5).
`ConversationStoreRegistryImpl` selects the store by `type()`. Reference implementation: the in-process
store (`InProcessConversationStore` and its session/context). Context subtypes are discovered via
`ServiceLoader`: annotate the context with `@JsonTypeName` and list it in a `ConversationContextSubtypes`
implementation (see `BuiltInConversationContextSubtypes`). A broken provider entry is logged at ERROR
level and skipped; it never disables the other subtypes. For a custom store outside this module,
see [camunda-agentic-ai-customizations](https://github.com/maff/camunda-agentic-ai-customizations).

A store in this repository adds a subclass of `ConversationStoreToolCallAdmissionTest`. The subclass
supplies the store and an execution context, and the test checks that the kind and the rejection of a
tool call survive store and load.

### Add a runtime tool

> **Experimental.** The runtime tool SPI (`RuntimeTool`, `RuntimeToolCall`, `RuntimeToolContext`,
> `RuntimeToolResult`, `ToolCallEffect` and `RuntimeToolException`, package `aiagent.api.tool` of
> `aiagent-api`) is experimental since 8.11 and may change in an incompatible way in a minor release.

A runtime tool is a tool the connector runtime executes itself, without activating a BPMN element: the model sees its
definition next to the tools of the process and the agent executes the call, in process. A built-in tool is a runtime tool
the connector ships. The built-in tools `LoadDocumentTool` (`c8__load_document`) and `ReturnDocumentTool`
(`c8__return_document`) are in `aiagent/tool/runtime/builtin` of `connector-aiagent` and use only this SPI.
`BuiltInRuntimeToolsArchTest` limits their dependencies. `AgenticAiConnectorsAutoConfiguration` wires them as the beans
`aiAgentLoadDocumentRuntimeTool` and `aiAgentReturnDocumentRuntimeTool`. A bean with the bean name of a built-in tool
replaces it. A bean with another bean name and the name of a built-in tool fails the startup, because tool names are
unique. The rationale is in [ADR 016](../adr/016-runtime-tools.md) and [ADR 018](../adr/018-document-flow.md), and for the
context of a tool in [ADR 027](../adr/027-runtime-tool-context.md). The contract of every type is in its javadoc; `RuntimeTool` is the entry point, and `RuntimeToolTestConfiguration` in the e2e
module of the AI Agent is a small example.

**To add a tool**

1. Pick a name with a vendor prefix such as `acme_`; `c8__` is the prefix of the built-in tools. A tool of the process must
   not have the name while the tool is enabled: the agent job fails with `ERROR_CODE_TOOL_NAME_CONFLICT`. No prefix
   is checked or reserved, only the exact name.
2. Build the definition with `ToolDefinition.runtime(...)` and `LinkedHashMap`s for the schema: the order of a map such
   as `Map.of` differs between JVMs, and the order of the parameters is part of the configuration fingerprint.
3. Implement `call`. Return `RuntimeToolResult.error(...)` or throw a `RuntimeToolException` for a failure the model can
   act on; any other exception fails the job. Keep no state in the tool: an agent runs one job after the other, possibly
   on different workers.
4. Override `isEnabled` if the tool is offered only to some agents. It reads the job and the agent instance from the
   `RuntimeToolContext`, and is called when the tools of a job are assembled and again when a call is executed.
   Keep its answer stable while an agent instance runs: the tools are part of every model request, so a change
   invalidates the prompt cache of the provider and shows the model a different set of tools.
   A tool with a document parameter, or one that returns the effect `AddDocumentContent` or `SelectResponseDocument`,
   must not be enabled for an agent instance without the `documents` feature: the job fails, for a tool with a document
   parameter with `DOCUMENT_PARAMETER_NOT_SUPPORTED`. Read `context.supports(AgentFeatures.DOCUMENTS)` in `isEnabled`.
   A document in the content of a result works for every agent instance.
5. Register the tool as a Spring bean of type `RuntimeTool`. `RuntimeTools` rejects blank and duplicate names and
   definitions that do not declare the kind `RUNTIME` at startup. The `runtimeTools` feature only decides whether the tools are
   offered: an agent instance without it is offered no runtime tool.

**Execution contract**

- *At least once.* A retried job executes the call again, so make side effects outside the agent idempotent. The effects of
  an attempt that did not complete the job are discarded.
- *Bounded execution time.* A call is executed in the thread of the job, without a timeout: stay well below the job timeout.
- *Order and concurrency.* The results of a batch are applied in call order. `call` and `isEnabled` may be called from different
  threads, and a `RuntimeToolContext` is safe to read concurrently.
- *Mixed batches.* Runtime calls of a message that also calls process tools are executed in the job that composes the next turn
  ([What Happens When Tools Complete](agentic-loop.md#what-happens-when-tools-complete)); a message that calls runtime tools only has them executed in the same job and calls the model again.
- *Failures.* A call of a tool that is not offered in the job is rejected and gets the error result "does not exist" from the
  agent; it never reaches the tool, also when a tool of that name is enabled later. A call of a tool that is no longer
  enabled when it is executed ("is not available"), a `RuntimeToolException` and `RuntimeToolResult.error` give an error
  result the model reads. A call whose arguments break the input schema of the tool is rejected the same way and never
  reaches the tool, so `call` can rely on the schema (`format` is not checked). The input schema must compile: no `$ref`
  to a resource outside the schema, a known `$schema`, a `pattern` that the Java regular expression engine accepts,
  and no `$ref` that refers to the schema itself without descending into the arguments. Otherwise the job fails with `TOOL_INPUT_SCHEMA_INVALID` when the model calls the tool. The agent flags the result of a rejected call and each of these error results as a tool call
  error ([ADR 023](../adr/023-flag-failed-tool-call-results.md)).

**Document parameters.** A parameter that carries a document is declared with `AgentDocumentHandle.schema(...)`. The agent
resolves it before the call: `RuntimeToolCall` holds the `AgentDocumentId` of the document, which `argumentsAs` binds to a
property typed `AgentDocumentId`. A call with a value that is not the handle of a known document is rejected at admission,
and the tool is not called. The tool gets the id of a known document and need not check it.

**Documents.** `RuntimeToolContext#document(AgentDocumentId)` returns the `Document` of the connector SDK for a known
document. A result holds a document as the `Document` of the connector SDK, and the model reads its handle; the Javadoc of
`RuntimeToolResult` has the rules. `RuntimeToolContext#documentFactory` creates a document in the document store of the
job.

**Effects.** `Success.withEffect(ToolCallEffect)` adds an effect, such as `ToolCallEffect.addDocumentContent(id)`, which
adds the content of a document to the next request (`LoadDocumentTool`), or `ToolCallEffect.selectResponseDocument(key,
id, description)`, which selects a document for the final response (`ReturnDocumentTool`); the Javadoc of `ToolCallEffect`
has the rules.

The framework offers the definitions next to the process tools (they are part of the configuration fingerprint and never
of `AgentContext.toolDefinitions`), turns the content into a tool result, registers the documents it returns after the
calls ran when the agent instance has the `documents` feature, and reports the tool and its calls to agent instance history without an element id.
