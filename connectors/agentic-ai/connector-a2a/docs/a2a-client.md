# A2A Integration Reference

This document provides a comprehensive, code-level reference for the A2A (Agent-to-Agent) integration in the
`agentic-ai` module. A2A enables the AI Agent to interact with remote autonomous agents via the A2A protocol.

For the core AI Agent architecture, see [`agentic-loop.md`](../../docs/architecture/agentic-loop.md).
For the Gateway Tool Pattern that A2A implements, see [`extension-points.md`](../../docs/architecture/extension-points.md#gateway-tool-pattern).

## Connector Types

**A2A Client Outbound** (`A2aClientOutboundConnectorFunction`):
- Type: `io.camunda.agenticai:a2aclient:0`
- Sends messages to remote A2A agents and fetches agent cards
- Two modes: standalone and AI Agent tool

**A2A Client Polling Inbound** (`A2aClientPollingExecutable`):
- Type: `io.camunda.agenticai:a2aclient:polling:0`
- Intermediate catch event / receive task
- Polls remote A2A server for task completion (async tasks)

**A2A Client Webhook Inbound** (`A2aClientWebhookExecutable`):
- Type: `io.camunda.agenticai:a2aclient:webhook:0`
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

### A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode (sealed)

- `Blocking` — waits synchronously for completion
- `Polling` — returns immediately; polling inbound connector retrieves result later
- `Notification` — configures webhook URL for push notifications

## SDK Adapter Package

All code that uses the A2A Java SDK (`org.a2aproject.sdk`) lives in the package
`io.camunda.connector.agenticai.a2a.client.common.sdk` and its subpackages. The ArchUnit rule
`VendorSdkArchTest` fails the build when any other package imports an SDK type. Code outside the adapter uses
only these neutral types:

- `A2aSdkAgentCard`: opaque wrapper around the SDK agent card. It exposes `name()` only.
- `A2aOutgoingMessage`: text, documents, context ID, task ID and reference task IDs of a message to send.
- `A2aSdkClientListener`: receives `A2aSendMessageResult` values and errors from the client. `A2aSdkClientListener.NOOP` ignores both.
- `A2aTaskNotificationParser`: parses a push notification payload into an `A2aTask`.

### A2aSdkClientFactory / A2aSdkClientFactoryImpl

Creates an `A2aSdkClient` from an `A2aSdkAgentCard`, an `A2aSdkClientListener`, and an `A2aSdkClientConfig`.

Transport selection is based on what the remote agent card advertises:
- JSON-RPC over HTTP
- REST
- gRPC (using `ManagedChannelFactory` for channel lifecycle)

The SDK sends the header `A2A-Version: 1.0` on every request on all three transports. The SDK does not add it to the
agent card request, so `A2aAgentCardFetcherImpl` adds it. JSON-RPC and REST use the HTTP client from
`A2aHttpClientFactory`, which applies the proxy configuration. gRPC gets the proxy from `ManagedChannelFactory`.

### A2aSdkClient (AutoCloseable)

Thin wrapper around the A2A SDK `Client`:
- `sendMessage(A2aOutgoingMessage)`: builds the SDK message and wraps `A2AClientException` in `ConnectorException`.
  An HTTP 401 or 403, or a gRPC `UNAUTHENTICATED` or `PERMISSION_DENIED`, becomes `A2A_CLIENT_AUTHENTICATION_FAILED`.
  The message names the security schemes of the agent card and the field 'Authentication'.
- `getTask(String taskId, int historyLength)`: returns an `A2aTask`. It reports SDK failures as
  `A2A_CLIENT_TASK_RETRIEVAL_FAILED` without pointing polling users to an authentication field.
- `close()`: shuts down the SDK client and the gRPC channels

### A2aSdkClientConfig

- `historyLength: int`: number of history messages to request
- `blocking: boolean`: the SDK polls internally and blocks
- `pushNotificationConfig`: webhook configuration (mutually exclusive with blocking). The SDK supports one
  authentication scheme. If the configuration has more than one, the factory throws a `ConnectorInputException`.
- `authentication: A2aAuthentication`: the credentials for the remote agent.

### A2aHttpClientFactory

Builds a `JdkA2AHttpClient` from the SDK on a JDK `HttpClient` that has the proxy configuration applied. The client does not follow
redirects. JSON-RPC and REST POST calls follow one redirect through the SDK. GET calls, including the agent card request and
the REST `getTask`, do not follow redirects. A redirect to another origin drops the proxy credentials.

### ManagedChannelFactory

Creates and tracks `io.grpc.ManagedChannel` instances with coordinated shutdown: 5-second graceful window, 2-second
forced shutdown.

When a connector proxy is configured for the scheme that `grpc.useTls` selects (https when true, http when false),
the channel connects through it with the configured credentials. Without one, the channel uses gRPC's default
proxy detection (the JVM proxy settings).

## Outbound Authentication

`A2aAuthentication` (package `a2a.client.common.model.auth`) is a sealed interface with one record per scheme:
`NoAuthentication`, `BasicAuthentication`, `BearerAuthentication`, `ApiKeyAuthentication` and `OAuthAuthentication`
(OAuth 2.0 client credentials). The API key goes in a request header with a configurable name. The names
A2A-Version and Content-Type are reserved, regardless of case. Each record's `toString()` redacts the secrets.

`A2aAuthenticationHeadersResolver#resolveHeaders` turns an `A2aAuthentication` into request headers. It resolves an
OAuth token through `OAuthClientCredentialsTokenResolver` for each request; the token resolver caches the token. A
failed token request becomes a `ConnectorException` with the code `A2A_CLIENT_AUTHENTICATION_FAILED`. The connector
reports the token request's error code without attaching the underlying exception.

`A2aSdkClientFactoryImpl` registers one `A2aAuthenticationInterceptor` on all three transports. It adds the resolved
headers to each JSON-RPC and REST request, and to the metadata of each gRPC call.

The outbound connector reads the credentials from `A2aRequestData#authentication` and passes them to the message
sender. `A2aAgentCardFetcherImpl` sends the same headers with the agent card request only when
`A2aRequestData#authenticateAgentCardRequest` is true, see `A2aRequestData#agentCardAuthentication`. The polling
connector fetches a public Agent Card without credentials. A rejected polling fetch reports an Agent Card
retrieval failure without pointing to outbound authentication fields.

## Converter Chain

All converters are in the adapter package `common.sdk.convert`.

### SDK to Domain

**`A2aSdkObjectConverter` / `A2aSdkObjectConverterImpl`**: Converts A2A SDK types to Camunda domain types:
- `convert(Message)` gives `A2aMessage` (maps parts via `A2aPartConverter`)
- `convert(Task)` gives `A2aTask` (maps status, artifacts, history)

**`A2aPartConverter` / `A2aPartConverterImpl`**: Converts SDK `Part` to `A2aPart`:
- `TextPart` to `A2aTextPart`
- `DataPart` to `A2aDataPart`
- Other parts: `RuntimeException` (not yet supported)

### Domain to SDK

**`A2aDocumentToPartConverter` / `A2aDocumentToPartConverterImpl`**: Converts Camunda `Document` to A2A `Part`:
- `application/json` to `DataPart`
- `text/*`, `application/xml`, `application/yaml` to `TextPart`
- PDF, JPEG, PNG, GIF, WEBP to `FilePart` (base64-encoded). If the document has no name, the name is `document`.
- Others: `A2aDocumentConversionException`

### Response Handling

**`A2aSendMessageResponseHandler` / `A2aSendMessageResponseHandlerImpl`** (in `common.sdk`): Handles A2A SDK `ClientEvent`:
- `MessageEvent` is converted via `A2aSdkObjectConverter.convert(Message)`
- `TaskEvent` is converted via `A2aSdkObjectConverter.convert(Task)`; throws on the `AUTH_REQUIRED` state

### Push Notification Parsing

**`A2aTaskNotificationParser`**: Parses the webhook payload with the SDK JSON
utility as a streaming event. It accepts a `Task` only and throws `IllegalArgumentException` for any other event.

## Async Patterns

### Blocking (synchronous)

- `responseRetrievalMode = Blocking`
- SDK polls internally; `A2aMessageSenderImpl` blocks on `CompletableFuture` with configurable timeout
- Full result returned synchronously from the outbound connector
- Best for short-lived agent interactions

### Polling

```
A2A Client Outbound (sendMessage) → get taskId (submitted/working)
  ↓
A2A Client Polling (intermediate catch event) → polls until completed
  ↓
Result correlation
```

- Outbound returns partial `A2aTask` with `pollingData.id = task.id`
- Two-level polling scheduler:
  - `A2aPollingProcessInstancesFetcherTask` (outer, default 5s): refreshes active process instance list
  - `A2aPollingTask` (inner, default 10s): polls task status per instance
- Direct correlation shortcuts: messages and terminal-state tasks are correlated immediately

### Push Notification (webhook)

```
A2A Client Outbound (sendMessage) → get notification token
  ↓
A2A Client Webhook (intermediate catch event) → waits for callback
  ↓
Result correlation
```

- Outbound configures push notifications on SDK client: `webhookUrl`, `token`, credentials
- `A2aClientWebhookExecutable` receives POST, deserializes `Task`, verifies optional HMAC, correlates

## Spring Configuration

### A2aClientAutoConfiguration

Auto-configuration for the A2A client connectors, ordered after `AgenticAiCommonAutoConfiguration`.
Imports `A2aClientOutboundConnectorConfiguration`, `A2aClientPollingConfiguration` and
`A2aClientWebhookConfiguration`; each of them imports `A2aClientCommonConfiguration`.

### A2aClientCommonConfiguration

Active when at least one of the outbound, polling or webhook configurations is enabled. Registers: `A2aPartConverter`, `A2aSdkObjectConverter`, `A2aDocumentToPartConverter`,
`A2aSendMessageResponseHandler`, `A2aTaskNotificationParser`, `A2aAuthenticationHeadersResolver`, `A2aAgentCardFetcher`,
`A2aSdkClientFactory`

Config: `camunda.connector.agenticai.a2a.client.transport.grpc.useTls` (default: `true`)

### A2aClientOutboundConnectorConfiguration

**Condition**: `camunda.connector.agenticai.a2a.client.outbound.enabled` (default: **true**)

Registers: `A2aMessageSender`,
`A2aClientRequestHandler`, `A2aClientOutboundConnectorFunction`

### A2aClientPollingConfiguration

**Condition**: `camunda.connector.agenticai.a2a.client.polling.enabled` (default: **true**)

Registers: `A2aPollingExecutorService` (default 10 threads), `A2aClientPollingExecutable` (prototype scope)

Config: `camunda.connector.agenticai.a2a.client.polling.threadPoolSize` (default: `10`)

### A2aClientWebhookConfiguration

**Condition**: `camunda.connector.agenticai.a2a.client.webhook.enabled` (default: **true**)

Registers: `A2aClientWebhookExecutable` (prototype scope)

## Error Codes

From `A2aErrorCodes`:

| Constant                                              | Value                                               | Context                                                                                            |
| ----------------------------------------------------- | --------------------------------------------------- | -------------------------------------------------------------------------------------------------- |
| `ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT` | `A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT`          | Blocking mode timeout waiting for response                                                         |
| `ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED`   | `ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED` | Failed to fetch agent card from remote server                                                      |
| `ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_FAILED`           | `A2A_CLIENT_SEND_MESSAGE_FAILED`                    | Error sending message to remote agent                                                              |
| `ERROR_CODE_A2A_CLIENT_TASK_RETRIEVAL_FAILED`         | `A2A_CLIENT_TASK_RETRIEVAL_FAILED`                  | Error polling task status                                                                          |
| `ERROR_CODE_A2A_CLIENT_AUTHENTICATION_FAILED`         | `A2A_CLIENT_AUTHENTICATION_FAILED`                  | Agent rejected an outbound request, OAuth token request failed, or API key header name is reserved |

## Key Source Files

| File                                      | Purpose                                           |
| ----------------------------------------- | ------------------------------------------------- |
| `A2aClientOutboundConnectorFunction.java` | Outbound connector entry point                    |
| `A2aClientRequestHandlerImpl.java`        | Handles fetchAgentCard and sendMessage operations |
| `A2aClientPollingExecutable.java`         | Polling inbound connector                         |
| `A2aClientWebhookExecutable.java`         | Webhook inbound connector                         |
| `A2aSendMessageResponseHandlerImpl.java`  | Handles message/task events from A2A SDK          |
| `A2aMessageSenderImpl.java`               | Sends messages to remote A2A agents               |
| `A2aAgentCardFetcherImpl.java`            | Fetches agent cards from remote servers           |
