# Chat model provider SPI

## The `ChatModel` provider SPI (ADR 009)

`ChatModel` (`aiagent/api/chatmodel/ChatModel.java`) is the provider SPI: an `AutoCloseable` exposing a
single `ChatResult execute(ChatRequest request)`. `ChatRequest` bundles the `AgentExecutionContext` and
the windowed `ConversationSnapshot` (`BaseAgentRequestHandler` builds the snapshot via
`documentHandling.forModel(conversation.window(agentConfiguration.contextWindowSize()), agentContext, documentFactory, unreadable)`
with the document handling of the instance, the document factory of the job and the documents that the provider cannot read
in this model call). `ChatResult` is a sealed `Completed |
Continuation`, each carrying the produced `AssistantMessage` and `AgentMetrics` for that one round-trip:
- **`Completed`** — the round-trip finished the agent's turn; no further model call is needed for it.
- **`Continuation`** — the provider paused mid-turn (e.g. Anthropic's `pause_turn` stop reason) and
  must be called again, without new user/tool input, to continue producing the same logical turn.

A `ChatModel` instance serves a single agent request across all of its continuation rounds and is
resolved and closed per request (try-with-resources) via `ChatModelRegistry`, so a provider may hold
per-invocation resources without a shared singleton lifecycle. A `ChatModelFactory`
(`aiagent/api/chatmodel/ChatModelFactory.java`) exposes `supports(ChatModelConfiguration)` and
`create(ChatModelConfiguration)`. A factory that creates an HTTP client MUST apply the configured
proxy support, so that the client honors the `CONNECTOR_HTTP_PROXY_*` and `CONNECTOR_HTTPS_PROXY_*`
settings, and the `CONNECTOR_HTTP_PLAIN_PROXY_*` and `CONNECTOR_HTTPS_PLAIN_PROXY_*` settings when
they are configured. JDK HTTP clients cannot use proxies that run on https, so they need the plain
proxy variables. Use `AgenticAiHttpProxySupport` (module `agentic-ai-common`) for JDK and OkHttp
clients, `AwsSdkHttpProxySupport` for AWS SDK clients, `AzureHttpProxySupport` for Azure SDK clients,
`GoogleAuthHttpProxySupport` for the token requests of Google auth library credentials and
`ChatModelHttpProxySupport` for LangChain4j. `ProxySupportArchTest` enforces this for the
providers in this repository. `AgenticAiHttpProxySupport#okHttpProxy` takes the endpoint that the client
connects to. For a non-proxy host (`http.nonProxyHosts` or `CONNECTOR_HTTP_NON_PROXY_HOSTS`), it returns
`Proxy.NO_PROXY`, a direct connection, whether or not a connector proxy is configured. For any other host, it
returns the connector proxy of the scheme, or empty when the scheme has none.

The tool call results in the snapshot can be flagged as tool call errors. A provider that has an error field for tool
results may map `ToolCallResultContent.error()` to it. A provider without one sends the content.

`ChatModelConfiguration` is a neutral descriptor a factory inspects to decide whether it can serve a
request. It exposes just `provider()` (the provider discriminator) and `model()` (the model
identifier) — enough for routing and agent-instance reporting — and is the type carried through
`AgentConfiguration` (`chatModel()`) and dispatched on by the registry, so a provider can supply its
own configuration through the SPI rather than being confined to the module's built-in provider union.
The v2 request types (`ProviderConfiguration` in `request/v2`) are the concrete implementations contributed by this
module. They are the extension point for both built-in native providers and user-supplied factories via
`CustomProviderConfiguration` (see [`extension-points.md`](../../docs/architecture/extension-points.md#add-an-llm-provider)).
The v1 request binds the sealed `ProviderConfiguration` in `request/v1`, which is not a `ChatModelConfiguration`: the
v1 functions map it to the equivalent v2 configuration before the registry sees it.
`ChatModelRegistryImpl` asks every registered `ChatModelFactory` whether it `supports` the
configuration and routes to the single match; a configuration matched by zero factories throws
`IllegalArgumentException`, and one matched by more than one throws `IllegalStateException` — fail
loud rather than resolving implicitly.

## Normalized stop reasons & ChatModelRejectedException

`StopReason` is a sealed, provider-neutral finish reason on `AssistantMessage`. A provider that
recognizes an unrecoverable rejection condition throws `ChatModelRejectedException` (a sealed type,
one concrete subtype per condition) directly, at the point of detection, rather than returning data
for a caller to inspect. Each subtype carries an optional `PartialResult` — the assistant message
and metrics already built for the turn, when any exist; a provider that rejects the request before
producing any content has none. `BaseAgentRequestHandler` catches the sealed type around each
`chatModel.execute(...)` call and maps it to the matching coded `ConnectorException` (see
[Error Codes](../../connector-aiagent/docs/error-codes.md)) before ingesting anything, so a rejected turn is never persisted to
conversation memory.

## Failure to read document content

A `ChatModel` that fails to read the content of a document keeps that failure as the cause of the exception it throws.
For an agent instance that tracks its documents, `BaseAgentRequestHandler` finds a document whose content is no longer
in its store in the cause chain and continues the agent without that content (see [ADR 029](../../docs/adr/029-unavailable-documents.md)).

A converter that cannot convert the content type of a document, or finds it unset, attaches an `AgentDocumentUnreadableException`
for the document as the cause of the exception it throws, and keeps the type, the error code and the message of that exception.
For an agent instance that tracks its documents, `BaseAgentRequestHandler` finds it in the cause chain and calls the model again
with a note in place of the content of that document for the rest of the model call (see [ADR 031](../../docs/adr/031-unreadable-documents.md)).
Any other failure of a provider, such as a document that the converter accepts and the API of the provider rejects, still fails the job.

## Tool call arguments

A `ChatModel` may set `ToolCall.rejection` on a call whose arguments the model sent as text that is not a JSON object. The
call then has no arguments, and `ToolCallAdmission` keeps the rejection for an offered tool. The rejection is an error text that
names the problem and quotes a bounded part of the sent text; the call keeps no arguments. See
[ADR 028](../../docs/adr/028-argument-syntax-check-by-the-chat-model.md).
