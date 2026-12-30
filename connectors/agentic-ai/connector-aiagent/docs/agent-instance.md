# Agent Instance Integration

The agent reports its lifecycle to the engine's **agent instance** API via `AgentInstanceClient`
(`CamundaAgentInstanceClient`). Every call goes to the cluster serving the job's physical tenant,
resolved per invocation from the `AgentExecutionContext`'s `JobContext` through
`PhysicalTenantClientSelector`. Update calls silently skip when the `agentInstanceKey` is `null`
(agents that pre-date the feature); create has no such key to check, since it produces one. All calls
retry transient failures via `CamundaApiRetry`. A `404` from `create` is treated as **permanent** (not
retried): its write endpoint is `x-eventually-consistent: false` and validated against primary
processing state, with Zeebe's key-based partition routing guaranteeing the create is visible to the
same partition before the key is ever returned to the caller. A `404` from any `update()` call
(`applyTurnStart`/`applyTurnCompletion`/`applyToolCallResults`/`applyToolDiscoveryStart` — each sending
`jobKey`/`jobLeaseToken` on a `history(...)` batch, empty for `applyToolDiscoveryStart`) is instead
treated as job supersession — see below.

## The two-call-per-turn design (ADR 013)

Per turn, the agent issues exactly two batched `update()` calls, each carrying `jobKey` and
`jobLeaseToken` (both mandatory steps on the agent-instance command builder) alongside a `history(...)`
list — never a separate create-history command:

- **`applyTurnStart`** (`BaseAgentRequestHandler.proceed`, before the LLM call): moves the agent
  instance to `THINKING` and appends the current turn's input-message history items (see below),
  prepending a `CONFIGURATION` item when the model, provider, system prompt, tool list, or model-call
  limit changed since the previous turn.
- **`applyTurnCompletion`** (`BaseAgentRequestHandler.driveContinuationLoop`, once per round including
  intermediate `ChatResult.Continuation` rounds): appends one `ASSISTANT` item carrying that round's
  assistant text, `toolCalls`, and metrics (input/output tokens + `durationMs`, measured by the
  `ChatModel` implementation itself and carried on `AgentConversationTurn.metrics()`), and sets the
  status — `THINKING` again on a continuation round, the terminal status (`IDLE`/`TOOL_CALLING`,
  based on that round's own tool-call count) on the final round. Exactly one status per call; metrics
  are per-round, never summed across rounds at the handler level.

Once a batch is attached to an `update()` command, the engine only allows `status` at the request
level — `model`/`provider`/`systemPrompt`/`limits`/`tools` can only change through a `CONFIGURATION`
history item. Of those, `systemPrompt`, `tools`, `limits`, and `provider` are re-pushed on every
`CONFIGURATION` item; `model` stays fixed at `create` time. The reported `provider` is a more
specific identifier than the plain `provider()` constant — it also covers backend and, for OpenAI,
API family (e.g. `openai/completions/custom`, `anthropic/aws-bedrock-mantle`) — so a configuration
change limited to that no longer goes unnoticed.

There is no more deferred, completion-listener-driven agent instance update: `applyTurnStart` and
`applyTurnCompletion` both fire synchronously inline, so a job that never completes (crash, timeout)
simply leaves the agent instance at its last-written status — the next activation overwrites it, the
engine never rolls it back. The `TOOL_DISCOVERY` status patch (`dispatchToolDiscovery`) is sent the
same way, synchronously, via `applyToolDiscoveryStart` (an empty-history batch through the same
batched `update()` mechanism).

## Conversation history items

- A `UserMessage` → one `USER` item (covers the user prompt, event messages, virtual
  document messages and the derived message with the content of documents that the tool results ask for). A message of an agent
  instance without the `documents` feature is reported as stored; the documents of one that tracks them are reported as
  described below.
- A `ToolCallResultMessage` → **one `TOOL_RESULT` item per result**, each with that result's content
  block(s) and a single-entry `toolCalls` array `{toolCallId: result.id(), toolName: result.name(),
  elementId, arguments}` correlating it back to the originating tool call. The `arguments` are the
  originating request arguments, looked up by tool-call id from the previous turn's assistant tool
  calls (`AgentConversation.lastTurn()` — the previous turn while the current one is still pending —
  → `AgentConversationTurn.toolCallsById()`), so each `TOOL_RESULT` item is self-contained for the
  paginated history API and need not be joined back to the `ASSISTANT` item. Event results
  (`id == null`) have no originating call and carry `{}`; a result with a non-null id and no matching
  tool call is an invariant violation and fails the turn.
- **Documents in the history** (an instance that tracks its documents). The history shows the handles the model reads.
  The stored conversation holds each document as its marker ([ADR 022](../../docs/adr/022-stored-form-of-documents.md));
  the history never shows a marker. A marker that is the whole object of a block is its handle, as an `OBJECT` block of
  its own that holds exactly the handle (`type` = `camunda.agenticai.documentHandle`), followed by its `DOCUMENT` block
  (the document block), so a consumer can render it as a card. An object with markers in it is reported as the object
  with the handle objects nested, followed by one document block per document. In an item, each block that holds
  handles is followed by the document blocks of its documents, one per document, in the order of their first handle in
  that block. A handle whose id the agent does not know has no document block. Only a handle that the agent writes for a
  document of its own is followed by its document block. A handle in incoming data is data
  ([ADR 022](../../docs/adr/022-stored-form-of-documents.md#reserved-types-and-literals)): for example, a handle that
  the model puts in a tool argument that is not a document parameter, and that the tool returns, is shown as it arrived,
  without a document block, also when the agent knows its id. A literal is reported as the object it
  wraps. A text is reported as it is, also when it holds a handle. The result of `c8__load_document` shows the text of
  the tool, the handle of the loaded document and its document block. The derived message with the
  content of the documents that the tool results ask for is written once, at the start of the turn, under an id derived
  from the id of the first tool call of the batch: its preamble text and, per document, the handle object and its
  document block. The history view of a stored item depends only on the item and the delivery of its documents, never on
  the placement of the content, the model or the window. A document block is the card of its document, also where the
  model reads only the handle; the content that the model reads after the tool results shows in the derived message.
  The core renders this history view (`DocumentHandling.historyView`, against the agent documents of the job), and
  `AgentInstanceClient.applyTurnStart` and `applyToolCallResults` take it and write it as it is; the client and the
  history mapper read no document setting and render no document. An agent instance that does not track its documents
  reports its messages as they are stored.
- **The typed document block** ([ADR 029](../../docs/adr/029-document-blocks-in-the-agent-instance-history.md)). Each
  document block of an instance that tracks its documents carries the `handle` that the model read for the document and
  its `delivery`. The history view writes them as the metadata of its `DocumentContent` (`HistoryDocumentBlock`), and
  `AgentInstanceHistoryMapper` maps them to the block. The `handle` has the `type` and the `id` of the handle that the
  model read and no other field. The `delivery` is `CONTENT` for a document whose content the expansion puts next to its
  handle in that message (`DocumentExpander.contentNextToHandle`), and `REFERENCE` for every other document of the item:
  the result of `c8__load_document` has the `REFERENCE` block, and the derived message has the `CONTENT` block. A document
  block without the metadata of the history view, which is a document of an instance that does not track its documents,
  is reported with the delivery `CONTENT` and no handle. A document block of the history has no other delivery: a
  document that a tool call took in its arguments is not a block of its result.
- **Argument documents of a tool call.** The `toolCalls` entry of an `ASSISTANT` item and the single entry of a
  `TOOL_RESULT` item have `argumentDocuments` next to `arguments`: the Camunda documents that the call got in its
  arguments, each with its `handle` (`type` and `id`) and its `documentReference`. For an instance that tracks its
  documents, `DocumentHandling.argumentDocuments` reads them from the arguments of each call that was not rejected: it
  walks the arguments at any depth, in an object or in JSON text (`AgentDocumentHandle.idsIn`), and keeps each document
  that the agent knows once, in the order of its first handle. It reads no tool definition and no tool name, so an
  argument that is no document parameter counts too, and it never fails for an argument it cannot read. A rejected
  call, an id that the agent does not know and an instance that does not track its documents give no
  `argumentDocuments`. The request handler computes them once for the calls of the turn and once for the calls that the
  results of the turn answer, and passes them to `AgentInstanceClient.applyTurnStart`, `applyTurnCompletion` and
  `applyToolCallResults`; an event result has no call and no `argumentDocuments`.
- An `ASSISTANT` item's content blocks preserve the order the model produced them in because
  `AgentInstanceHistoryMapper.assistantContent` maps the source list directly. An assistant message
  with neither text/object/etc.
  content nor tool calls fails the turn (`IllegalArgumentException`) rather than falling back to a
  placeholder block.

**Local tool calls.** Calls of runtime tools (see [ADR 016](../../docs/adr/016-runtime-tools.md)) and rejected calls appear
in history like any other tool call, also a call of a process tool rejected for its document parameters ([Document parameters](document-parameters.md)). The `ASSISTANT` item lists every call the model issued and its metrics count every
one of them in `toolCalls`, whatever its kind. Their `TOOL_RESULT` items are written with the `applyTurnStart` that
carries them: the one of the round of the local tool call results of the same job when every call of the message is a local tool
call, or, in a mixed batch, the one of the job that composes the next turn from the process results and the local tool
call results. Both rounds of a
job are reported. They use the tool-call id as `historyItemId`, no `elementId` (there is no BPMN element, also not for a
rejected call), the completion time of the execution as `completedAt` and the originating arguments, like every other
result; an error result is plain text content, the history has no result status. A mixed batch completes its job with
`TOOL_CALLING`, a batch of local tool calls only with `THINKING` followed by the next round. The engine deduplicates
items by `historyItemId`, so results that more than one job writes appear once.

**What the history covers.** The history shows what the model sees. Each message of a model request has a history item:
the system prompt has the `CONFIGURATION` item, a user message a `USER` item, an assistant message an `ASSISTANT` item and
a tool result a `TOOL_RESULT` item. Process data stays in the variables of the tool elements. The history can show more
than the model sees, never less. Where a document enters the conversation, the history shows its handle and a `DOCUMENT`
block that the user can open, with the `delivery` of the document. The model request holds the handle, and the content
only when the content is delivered. The history API has no tool kind, no result status and no tool input schema. A
runtime tool is therefore recognizable only by its missing element id, and an error result is plain text. A document
that a tool call takes as a handle in its arguments, also `c8__return_document`, is in the `argumentDocuments` of the
call, and its result has no `DOCUMENT` block for it: the history shows the handle in the arguments and the text of the
result. A document that the agent returns is in `responseDocuments` of the final response.

**`historyItemId` (`AgentInstanceHistoryItemIds`).** Every history item carries a `historyItemId` so a
retried batch write, and the same result written by two jobs, dedup against the previous write (the engine keeps the first): `USER`/`ASSISTANT` items key off the domain
`Message.id()` (ADR 012); `TOOL_RESULT` items key off the originating tool-call id (so a streamed
early report and the later batch write for the same result dedup for free), falling back to a
deterministic hash of `elementId` + `completedAt` for id-less event results; `CONFIGURATION` items key
off `AgentConfiguration.fingerprint()` itself, so an unchanged configuration resent verbatim dedups
too. The fingerprint is a SHA-256 over a JSON serialization of the model, provider, system prompt,
model-call limit and tool definitions. The tool definitions are those the agent offers: the process tools and the
enabled runtime tools. The entries of every map are sorted by key, because the iteration order of a
tool's input schema is unspecified after a record builder copied it. The order of the parameters, of the tools and of
list values is significant, so the parameter order enters the hash as a list. The serialization is written and read
once before hashing, so a number hashes the same for a fresh tool definition and for one loaded from the process
variable. The fingerprint has its own mapper and does not inherit the settings of the connectors mapper; it writes a date or a
duration as ISO text, never as a timestamp.

**`producedAt` per item (ADR 008).** Every history item carries a required, non-null `producedAt`,
resolved before it reaches `AgentInstanceHistoryMapper`/`CamundaAgentInstanceClient` — neither
computes a timestamp itself. A `TOOL_RESULT` item uses `ToolCallResult.completedAt()`: the AHSP
`outputElement`'s engine timestamp (v11+ templates) if present, else a stateless `now()`
(`ToolCallResultCompletedAtResolver`, resolved at ingestion in `AgentInitializerImpl`; see ADR 008
for what the `now()` fallback does and doesn't cover). `USER`, `ASSISTANT`, and `CONFIGURATION` items
use a timestamp `BaseAgentRequestHandler.proceed` captures and passes down.

Each `toolCalls` entry carries the BPMN **`elementId`** alongside the (LLM-visible, possibly
namespaced) `toolName`. For tool results it is resolved once on the model (`ToolCallResult.elementId`) in
`GatewayToolHandlerRegistry#transformToolCallResults`, which `AgentConversationTurnInputComposerImpl` calls, and
read directly; for assistant tool calls the mapper resolves it from the namespaced name via `GatewayToolHandlerRegistry.resolveElementId`.
For ad-hoc tools the element id equals the tool name; for gateway tools (MCP/A2A) it is the BPMN
gateway element id parsed from the namespaced name; for runtime tools (calls, results and the tool entry
of the `CONFIGURATION` item) and for rejected calls it is `null`, because the engine field is nullable and neither has a
BPMN element. For calls and results the mapper reads `ToolCall.isLocal()` of the originating tool call; for
the tool list it reads the `kind` of the `ToolDefinition`, which is `RUNTIME` for the runtime tools the agent offers
(agent instances with the `runtimeTools` feature only).
The tool list of a `CONFIGURATION` item holds the process tools plus the enabled runtime tools
(`AgentConfiguration.toolDefinitions()`); the configuration fingerprint covers them.

Content blocks map by type: `TextContent` → text, `ObjectContent` → object (or JSON text),
`DocumentContent` → a Camunda document reference block. The history view of an agent instance that tracks its
documents holds no marker (see "Documents in the history"). External document references currently fall
back to an object/text block (see follow-ups). `ReasoningContent` maps to a tagged object containing
`camunda.agenticai.content.type`, optional `text`, and `payload`; `provider` and `metadata` are not
persisted. Replay-critical provider values must therefore remain durably preserved in `payload`.
For Gemini, the raw payload retains `thoughtSignature`, while the response converter also places a
base64 copy in transient `Content.metadata()` for the request converter to use during in-memory
replay. `AgentInstanceHistoryMapper` does not persist that metadata.
`ProviderContent` maps to an object wrapping its content discriminator, provider, and raw payload
(`AgentInstanceHistoryMapper`; neither content type is produced by the LangChain4j path yet). A
`ProviderContent` with non-blank `text` instead maps to a text content carrying only that `text`;
its lossless payload stays in conversation memory.

**Supersession as a non-retryable failure (ADR 013).** A `404` from a batched `update()` means the job
activation that issued it has been superseded by a later one (the engine rejects it because the job
is no longer active). `CamundaAgentInstanceClient` maps that specifically to a
`ConnectorRetryException` with `.retries(0)` and error code `AGENT_INSTANCE_SUPERSEDED`, so no retry
is provoked at any level — this applies uniformly to `applyTurnStart`/`applyTurnCompletion`/
`applyToolCallResults`/`applyToolDiscoveryStart`, the only writers of a batched `update()`.
`applyTurnStart`'s batch is the first write of the turn: an update for a job that is no longer active
is rejected there, before spending any model tokens. An update with a stale lease on a job that is
still active is accepted, and the engine skips its status change. Only `create` is rejected on a stale
lease.
See [`agentic-loop.md`](../../docs/architecture/agentic-loop.md#concurrency-challenges--race-conditions) for the job-lease mechanism.

**Streamed early (ADR 011).** `applyToolCallResults` fires from `BaseAgentRequestHandler.converse`'s
`Deferred` branch — before the turn's tool-call batch is complete — reporting whichever results have
arrived so far as a batched, status-less `update()`, one `TOOL_RESULT` item per result, same mapping
as above. The handler renders their history view with the same function as the turn start, against the agent documents
of the job with the documents of the arrived results registered in call order, in memory only, so both writes carry the
same item. It passes the argument documents of the calls of the previous turn, which the results answer. The one exception is a known limit of [ADR 022](../../docs/adr/022-stored-form-of-documents.md#the-history-view-in-the-core):
a Camunda document that is new in the batch and that two results return with different metadata shows the metadata of
its own result in this item, while the start of the turn shows the metadata of the first result in call order. The iteration key of this
write (`previousTurn.iterationKey() + 1`) is best-effort, not authoritative — the
batch-complete write's key is. `applyTurnStart` writes these items again once the batch
completes; the engine deduplicates them by `historyItemId` (camunda/camunda#58792), so no duplicate row remains. See
[`agentic-loop.md`](../../docs/architecture/agentic-loop.md#what-happens-when-tools-complete) and
[ADR 011](../../docs/adr/011-stream-tool-call-results-to-agent-instance-history.md).
