# A2A Integration Reference

This document provides a comprehensive, code-level reference for the A2A (Agent-to-Agent) integration in the
`agentic-ai` module. A2A enables the AI Agent to interact with remote autonomous agents via the A2A protocol.

For the core AI Agent architecture, see [`agentic-loop.md`](../../docs/architecture/agentic-loop.md).
For the Gateway Tool Pattern that A2A implements, see [`extension-points.md`](../../docs/architecture/extension-points.md#gateway-tool-pattern).

## Connector Types

**A2A Client Outbound** (`A2aClientOutboundConnectorFunction`):
- Type: `io.camunda.agenticai:a2aclient:1`
- Sends messages to remote A2A agents and fetches agent cards
- Two modes: standalone and AI Agent tool

**A2A Client Polling Inbound** (`A2aClientPollingExecutable`):
- Type: `io.camunda.agenticai:a2aclient:polling:1`
- Intermediate catch event / receive task
- Polls remote A2A server for task completion (async tasks)

**A2A Client Webhook Inbound** (`A2aClientWebhookExecutable`):
- Type: `io.camunda.agenticai:a2aclient:webhook:1`
- Intermediate catch event / receive task
- Receives push notifications from A2A servers
- HMAC signature verification for security

## Package Structure

See `io.camunda.connector.agenticai.a2a.client` — organized into `common`, `outbound`, `inbound/polling`, and `inbound/webhook` sub-packages. The AI Agent tool integration lives in `io.camunda.connector.agenticai.a2a.integration`.

The two sub-packages ship as separate Maven modules:

- `connector-a2a` holds `a2a.client` (the A2A Client outbound, polling and webhook connectors, their element templates
  and Spring auto-configuration). It depends on `agentic-ai-common` only.
- `aiagent-a2a-integration` holds `a2a.integration` (the gateway tool handler, resolver, tool call identifier, system
  prompt contributor and `A2aClientAgenticToolAutoConfiguration`, plus the `a2a/tool-input-schema.json` and
  `a2a/a2a-system-prompt.md` resources). It depends on `connector-a2a`, `aiagent-api`, `aiagent-model` and
  `agentic-ai-common`, not on `connector-aiagent`.

## Data Model

### Result Type Hierarchy

```
A2aResult (sealed interface, discriminated by "kind")
├── A2aAgentCard (kind: "agentCard")
│   └── name, description, skills: List<AgentSkill>
└── A2aSendMessageResult (sealed sub-interface)
    ├── A2aMessage (kind: "message")
    │   └── role, messageId, contextId, taskId, contents: List<A2aPart>
    └── A2aTask (kind: "task")
        ├── id, contextId
        ├── status: A2aTaskStatus
        │   └── state: TaskState, message: A2aMessage, timestamp
        ├── artifacts: List<A2aArtifact>
        │   └── artifactId, name, description, contents: List<A2aPart>
        └── history: List<A2aMessage>
```

`TaskState` enum: `SUBMITTED`, `WORKING`, `INPUT_REQUIRED`, `AUTH_REQUIRED`, `COMPLETED`, `CANCELED`, `FAILED`,
`REJECTED`, `UNKNOWN`

### A2aClientResponse

Wraps the connector output:
- `result: A2aResult` — the actual payload
- `pollingData: PollingData` — task/message ID for polling connector (nullable)
- `pushNotificationData: PushNotificationData` — token for webhook connector (nullable)

## Connector Modes & Operations

### A2aConnectorModeConfiguration (sealed)

Discriminated by `type`:

**`ToolModeConfiguration`** (`type = "aiAgentTool"`): AI agent tool mode.
- `toolOperation: A2aToolOperationConfiguration` — `operation` string + `params` map
- `sendMessageSettings: A2aCommonSendMessageConfiguration`

**`StandaloneModeConfiguration`** (`type = "standalone"`): Direct BPMN usage.
- `operation: A2aStandaloneOperationConfiguration`

### A2aStandaloneOperationConfiguration (sealed)

- `FetchAgentCardOperationConfiguration` (`operation = "fetchAgentCard"`)
- `SendMessageOperationConfiguration` (`operation = "sendMessage"`) with `A2aSendMessageOperationParameters` and
  `A2aCommonSendMessageConfiguration`

### A2aCommonSendMessageConfiguration (timeout and fallback)

The send always waits for the agent, up to `timeout` (default `PT2M`). The sealed `A2aTimeoutFallback` decides what the send does when the
timeout ends before the task is final or interrupted.

- `None` (id `none`, the default): the send fails with the error code `A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT`.
- `Polling` (id `polling`): the send returns the running task with `pollingData`. The polling connector reads the result later.
- `Webhook` (id `webhook`): the send returns the running task with `pollingData` and the push token. The send registers the callback when it
  sends the message, and the agent calls the webhook connector when it finishes. The Webhook ID is required.

The element template shows the group Response with the Response timeout, the Response timeout fallback, the Webhook ID (for Webhook only), and
the History length last.

## SDK Client Layer

The connectors use the A2A Java SDK 1.x (`org.a2aproject.sdk`) and support only A2A 1.0 servers. All SDK imports
live in the adapter package `a2a.client.common.sdk` and its sub-packages. `VendorSdkArchTest` enforces this rule.
Code outside the package uses the connector types `A2aSdkAgentCard` (opaque Agent Card handle), `A2aOutgoingMessage`,
`A2aSdkClientListener` and `A2aTaskNotificationParser`. An SDK major upgrade therefore stays inside this package.

### A2aSdkClientFactory / A2aSdkClientFactoryImpl

Creates an `A2aSdkClient` from an `A2aSdkAgentCard`, an `A2aSdkClientListener`, and an `A2aSdkClientConfig`.

Transport selection based on the `supportedInterfaces` of the remote Agent Card:
- `JSONRPCTransport` — JSON-RPC over HTTP
- `RestTransport` — REST
- `GrpcTransport` — gRPC (using `ManagedChannelFactory` for channel lifecycle)

The HTTP transports use the SDK `JdkA2AHttpClient`, built from the proxy-configured JDK `HttpClient`
(`A2aHttpClientFactory`).

### A2aSdkClient (AutoCloseable)

Thin wrapper around the A2A SDK `Client`:
- `sendMessage(A2aOutgoingMessage)` — builds the SDK user message, wraps `A2AClientException` in `ConnectorException`
- `getTask(String, int)` — returns the connector `A2aTask`, wraps `A2AClientException` in `ConnectorException`
- `close()` — shuts down SDK client and gRPC channels

### A2aSdkClientConfig

- `historyLength: int` — number of history messages to request
- `blocking: boolean` — SDK polls internally and blocks
- `pushNotificationConfig: PushNotificationConfig` — webhook config (mutually exclusive with blocking).
  A2A 1.0 supports one authentication scheme, so the first value of `authenticationSchemes` is used.

### A2aTaskNotificationParser

Parses the body of an A2A 1.0 push notification into an `A2aTaskNotification`. The webhook connector uses it.
A 1.0 agent pushes each event on its own, so the parser accepts a task (`{"task": {...}}`), a message, a status update
(`{"statusUpdate": {...}}`) and an artifact update (`{"artifactUpdate": {...}}`). The notification token header is not part
of A2A 1.0. The webhook correlates on the task id and does not read the header.

All requests carry the header `A2A-Version: 1.0`. The SDK transports set it on calls, and the Agent Card fetcher sets it
on the Agent Card request. An A2A 0.3 Agent Card fails with an error that states the supported protocol version.

### ManagedChannelFactory

Creates and tracks `io.grpc.ManagedChannel` instances with coordinated shutdown: 5-second graceful window, 2-second
forced shutdown.

## Converter Chain

### SDK → Domain

**`A2aSdkObjectConverter` / `A2aSdkObjectConverterImpl`**: Converts A2A SDK types to Camunda domain types:
- `convert(Message)` → `A2aMessage` (maps parts via `A2aPartConverter`)
- `convert(Task)` → `A2aTask` (maps status, artifacts, history)

**`A2aPartConverter` / `A2aPartConverterImpl`**: Converts SDK `Part` → `A2aPart`:
- `TextPart` → `A2aTextPart`
- `DataPart` → `A2aDataPart`
- `FilePart` with bytes → `A2aDocumentPart`: a Camunda document that keeps the media type, the file name and the metadata
- `FilePart` with a URI → `A2aDataPart` with the keys `url`, `filename` and `mediaType`. The connector does not download the file.

The converter creates a document each time it converts a raw part. The polling connector converts a task on every poll,
so a task with files can create the same documents more than once.

### Domain → SDK

**`A2aDocumentToPartConverter` / `A2aDocumentToPartConverterImpl`**: Converts Camunda `Document` → A2A `Part`:
- `application/json` → `DataPart`
- `text/*`, `application/xml`, `application/yaml` → `TextPart`
- Every other content type → `FilePart` (base64-encoded). The remote agent decides what it accepts.
- A content type that is not a media type → `A2aDocumentConversionException`

### Response Handling

**`A2aSendMessageResponseHandler` / `A2aSendMessageResponseHandlerImpl`**: Handles A2A SDK `ClientEvent`:
- `MessageEvent` → converts via `A2aSdkObjectConverter.convert(Message)`
- `TaskEvent` → converts via `A2aSdkObjectConverter.convert(Task)`. The states `input-required` and `auth-required` are normal results.

## Async Patterns

### The blocking wait and the timeout fallback

- `timeoutFallback = None`: `A2aMessageSenderImpl` sends a blocking request and waits on a `CompletableFuture` for the answer.
- `timeoutFallback = Polling` or `Webhook`: the sender sends a request that returns at once, because a blocking request gives no task ID before the
  task ends. The sender then waits by reading the task.
- If the agent answers with a task in the state `submitted` or `working`, the sender calls GetTask with a growing pause (500 ms, up to 5 s) until the task reaches a final or interrupted state
- A final state is `completed`, `failed`, `canceled`, or `rejected`. An interrupted state is `input-required` or `auth-required`. Both end the wait and return the task.
- One response timeout covers the send and the wait. With None, the send fails with the error code `A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT` when it ends first. With Polling or Webhook, the send returns the running task.
- The job stays open until the task ends or the timeout fires, so the job timeout of the task must be higher than the response timeout
- A process branches on the task state after the send. A final task continues. A running task goes to the polling or the webhook connector. The
  polling and the webhook connector must be modeled in the process.

### Polling fallback

- `timeoutFallback = Polling`

```
A2A Client Outbound (sendMessage) → waits up to the timeout, then returns the running task (submitted/working)
  ↓
A2A Client Polling (intermediate catch event) → polls until completed
  ↓
Result correlation
```

- Outbound returns the `A2aTask` with `pollingData.id = task.id`
- Two-level polling scheduler:
  - `A2aPollingProcessInstancesFetcherTask` (outer, default 5s): refreshes active process instance list
  - `A2aPollingTask` (inner, default 10s): polls task status per instance
- Direct correlation shortcuts: messages and terminal-state tasks are correlated immediately

### Webhook fallback

- `timeoutFallback = Webhook`

```
A2A Client Outbound (sendMessage) → waits up to the timeout, then returns the running task and the notification token
  ↓
A2A Client Webhook (intermediate catch event) → waits for callback
  ↓
Result correlation
```

- Outbound configures push notifications on SDK client when it sends the message. `A2aPushNotificationResolver` decides the callback URL, the token, and the credentials (see below).
- `A2aClientWebhookExecutable` receives the POST, verifies the optional HMAC and the webhook authorization, and parses the event
- A task or a message correlates as it is. A message correlates on its `taskId`.
- A status update has no artifacts. For a final or interrupted state, the webhook loads the full task with the A2A operation GetTask, using the
  connection and the authentication of the webhook. It tries three times. A rejected authentication or a card host that differs
  from the server URL fails the push without a retry.
- If the webhook cannot load the task, or has no server URL, it correlates the status with the task metadata
  `artifactsMissing: true`. A process can branch on this marker.
- An artifact update becomes a task in the state `working`. With the default activation condition and
  `consumeUnmatchedEvents`, the runtime answers it with HTTP 2xx and drops it.

### Webhook callback settings

A modeler enters a Webhook ID on the outbound task and the same Webhook ID on the webhook element. The runtime derives the rest.

| Runtime property                                           | Meaning                                                                       |
|------------------------------------------------------------|-------------------------------------------------------------------------------|
| `camunda.connector.agenticai.a2a.client.webhook.base-url`  | The public URL under which the runtime serves inbound webhooks, up to `/inbound` |
| `camunda.connector.agenticai.a2a.client.webhook.secret`    | A secret that the outbound and the webhook connector share                    |

- `A2aWebhookCallbackSettings` builds the callback URL as `base-url` plus `/` plus the Webhook ID.
- It derives the Basic password and the push token with HMAC-SHA256 over the secret and the Webhook ID. The user name is `a2a`.
- The remote agent receives these credentials in the push notification configuration and sends them back with each callback.
- With the authorization type None and a configured secret, the webhook accepts only the derived credentials. An explicit authorization type of the modeler wins.
- The advanced fields Webhook URL, Token, Authentication schemes, and Authentication credentials replace the matching derived value.
- A Webhook ID without the secret fails the send with the error code `A2A_CLIENT_WEBHOOK_NOT_CONFIGURED`.
- Every runtime replica must use the same secret, because any replica can receive the callback.

## Authentication

The `connection` of the outbound and polling connectors, and of the webhook, holds one authentication for every protocol call:
`noAuth` (default), `basic`, `bearer`, `apiKey` (in a header) and `oauth-client-credentials-flow`. The fields follow the MCP client.

- `A2aAuthInterceptor` adds the headers to the JSON-RPC, HTTP+JSON and gRPC calls. For OAuth, the token resolver runs on each call.
- The option `Authenticate Agent Card request` sends the credentials with the Agent Card request. Without it, the card request is public.
- `A2aCardHostGuard` runs when credentials are configured. Every interface of the card must point to the host of the server
  URL or to a host in `Additional trusted hosts`. The guard compares host names, not ports, because a gRPC interface commonly
  uses another port. A mismatch fails with `A2A_CLIENT_AGENT_CARD_HOST_MISMATCH`.
- A call that the remote agent rejects fails with `A2A_CLIENT_AUTHENTICATION_REJECTED`. The message names the security schemes of
  the Agent Card. The client finds the rejection by the SDK messages `Authentication failed` and `Authorization failed`.

## Spring Configuration

### A2aClientAutoConfiguration

Auto-configuration for the A2A client connectors, ordered after `AgenticAiCommonAutoConfiguration`.
Imports `A2aClientOutboundConnectorConfiguration`, `A2aClientPollingConfiguration` and
`A2aClientWebhookConfiguration`; each of them imports `A2aClientCommonConfiguration`.

### A2aClientCommonConfiguration

Active when at least one of the outbound, polling or webhook configurations is enabled. Registers: `A2aPartConverter`, `A2aSdkObjectConverter`,
`A2aAgentCardFetcher`, `A2aDocumentToPartConverter`, `A2aSendMessageResponseHandler`, `A2aTaskNotificationParser`,
`A2aAuthHeadersSupplierFactory`, `A2aSdkClientFactory`

Config: `camunda.connector.agenticai.a2a.client.transport.grpc.useTls` (default: `true`)

### A2aClientOutboundConnectorConfiguration

**Condition**: `camunda.connector.agenticai.a2a.client.outbound.enabled` (default: **true**)

Registers: `A2aMessageSender`, `A2aClientRequestHandler`, `A2aClientOutboundConnectorFunction`

### A2aClientPollingConfiguration

**Condition**: `camunda.connector.agenticai.a2a.client.polling.enabled` (default: **true**)

Registers: `A2aPollingExecutorService` (default 10 threads), `A2aClientPollingExecutable` (prototype scope)

Config: `camunda.connector.agenticai.a2a.client.polling.threadPoolSize` (default: `10`)

### A2aClientWebhookConfiguration

**Condition**: `camunda.connector.agenticai.a2a.client.webhook.enabled` (default: **true**)

Registers: `A2aClientWebhookExecutable` (prototype scope)

## Error Codes

From `A2aErrorCodes`:

| Constant                                                | Value                                                 | Context                                        |
|---------------------------------------------------------|-------------------------------------------------------|------------------------------------------------|
| `ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT`   | `A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT`            | The send timed out and the fallback is None    |
| `ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED`     | `ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED`   | Failed to fetch agent card from remote server  |
| `ERROR_CODE_A2A_CLIENT_AGENT_CARD_HOST_MISMATCH`        | `A2A_CLIENT_AGENT_CARD_HOST_MISMATCH`                 | A card interface points to an untrusted host   |
| `ERROR_CODE_A2A_CLIENT_AUTHENTICATION_REJECTED`         | `A2A_CLIENT_AUTHENTICATION_REJECTED`                  | The remote agent rejected the credentials      |
| `ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_FAILED`             | `A2A_CLIENT_SEND_MESSAGE_FAILED`                      | Error sending message to remote agent          |
| `ERROR_CODE_A2A_CLIENT_TASK_RETRIEVAL_FAILED`           | `A2A_CLIENT_TASK_RETRIEVAL_FAILED`                    | Error polling task status                      |

## Key Source Files

| File                                         | Purpose                                                       |
|----------------------------------------------|---------------------------------------------------------------|
| `A2aClientOutboundConnectorFunction.java`    | Outbound connector entry point                                |
| `A2aClientRequestHandlerImpl.java`           | Handles fetchAgentCard and sendMessage operations             |
| `A2aClientPollingExecutable.java`            | Polling inbound connector                                     |
| `A2aClientWebhookExecutable.java`            | Webhook inbound connector                                     |
| `A2aSendMessageResponseHandlerImpl.java`     | Handles message/task events from A2A SDK                      |
| `A2aMessageSenderImpl.java`                  | Sends messages to remote A2A agents                           |
| `A2aAgentCardFetcherImpl.java`               | Fetches agent cards from remote servers                       |
