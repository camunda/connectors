# Breaking Changes

<!-- docs-lint: history: names the types that earlier releases removed -->

This document tracks breaking changes relevant to [AI Agent customization](https://docs.camunda.io/docs/next/components/connectors/out-of-the-box-connectors/agentic-ai-aiagent-customization/).
The public documentation links here instead of repeating it. It targets developers who extend the AI Agent
connector in a Self-Managed or hybrid runtime (custom beans, SPI implementations, or code that depends
on the module's classes).

The agentic AI ecosystem evolves quickly. The APIs used for these customizations can change between
minor releases.

This list is curated: it covers the public SPIs (`aiagent-api`, the model types in `aiagent-model` and the
LangChain4j bridge of [ADR 019](adr/019-langchain4j-extension-bridge.md)), and the changes to defaults, limits,
configuration properties and public formats that existing deployments rely on. It does not cover every moved
class or changed signature. A bean or a provider class in `connector-aiagent` is not a public SPI. Compile your
extension against the new version to find the rest.

## Camunda 8.10 to 8.11

Summary of what changes for a custom extension. Details follow in the linked sections.

| Area                            | Affects                                                                 |
| ------------------------------- | ----------------------------------------------------------------------- |
| [Module split](#module-split)   | Every extension: Maven dependencies, some imports, memory and custom provider configuration, conversation context subtypes, auto-configuration |
| [MCP gateway tool property](#mcp-gateway-tool-property) | Runtimes that disable the MCP Client connectors as AI Agent tools |
| [Server URL validation](#server-url-validation) | MCP and A2A server URLs that are not HTTP or HTTPS URLs |
| [Turn input composer and response handler](#turn-input-composer-and-response-handler) | Custom `AgentConversationTurnInputComposer` and `AgentResponseHandler` |
| [Gateway tool handlers](#gateway-tool-handlers)              | Custom `GatewayToolHandler` that implements or calls `extractDocuments`, `initiateToolDiscovery`, `handleToolDiscoveryResults`, `isGatewayManaged` or `resolveElementId`, a handler that keeps its own properties in the agent context, code that uses `ContentTreeDocumentWalker`, a custom `ToolCallResultDocumentExtractor` bean, and instances without the `documents` feature that receive MCP and A2A documents |
| [Agent instance client and mappers](#agent-instance-client-and-mappers)      | Custom `AgentInstanceClient`, `AgentInstanceHistoryMapper`, `AgentInstanceToolMapper` |
| [Replaceable bean constructors](#replaceable-bean-constructors)              | Code that constructs the request handlers or the AI Agent connector functions |
| [Conversation window](#conversation-window)                                  | Code that calls `AgentConversation.window`                      |
| [Tool call error flag](#tool-call-error-flag) | Processes on the Anthropic provider whose model reads a rejected call, a runtime tool error or a flagged process tool result |
| [Runtime tools and tool names](#runtime-tools-and-tool-names)                | Processes with a tool element named like a runtime tool        |
| [Tool call argument check](#tool-call-argument-check)                        | Processes whose tools receive arguments that break their input schema |
| [Model classes](#model-classes)                                              | Code that constructs or pattern-matches the model records (`AgentContext`, `ToolCall`), switches over `Content` |
| [Persisted data](#persisted-data-8-11)                                       | Custom `ConversationStore` implementations, code reading stored messages, the agent context, stored tool calls or the `CONFIGURATION` items of the agent instance history, rollbacks, output mappings that set `toolCallError` |
| [V1 provider configuration](#v1-provider-configuration) | Runtimes that set the switch `rewrite-v1-provider-config-to-v2`, and custom LangChain4j factories |
| [OkHttp proxy lookup](#okhttp-proxy-lookup) | Custom chat model factories that call `AgenticAiHttpProxySupport.okHttpProxy` |
| [OAuth token errors](#oauth-token-errors) | Error handling that reads the token endpoint response after an OAuth client-credentials failure in MCP clients or model providers |

### Module split

The agentic AI connectors are split into several Maven modules, and each module owns its Java
packages ([ADR 015](adr/015-split-agentic-ai-into-modules.md)). The split keeps job types, element
templates, configuration properties and persisted data.

#### Artifacts

The `io.camunda.connector:connector-agentic-ai` artifact is replaced by the following artifacts in the
new group `io.camunda.connector.agenticai`:

| Artifact | Package root | Contents |
| ------------------------------- | --- | ------------------------------------------------------------------------- |
| `connector-aiagent` | `aiagent` (except `model`, `api`) | AI Agent connectors, chat model providers, conversation stores |
| `aiagent-api` | `aiagent.api` | Extension points: gateway tools, chat model, conversation storage, system prompt contributors |
| `aiagent-model` | `aiagent.model` | Agent model used by the extension points |
| `aiagent-tools-schema` | `tools.schema` | Ad-hoc tools schema resolution |
| `connector-ad-hoc-tools-schema` | `adhoctoolsschema` | Ad-hoc tools schema connector |
| `connector-mcp` | `mcp.client` | MCP client connectors |
| `aiagent-mcp-integration` | `mcp.integration` | MCP client as AI Agent gateway tool |
| `connector-a2a` | `a2a.client` | A2A client connectors |
| `aiagent-a2a-integration` | `a2a.integration` | A2A client as AI Agent gateway tool |
| `agentic-ai-common` | `common` | Shared helpers and HTTP support |
| `agentic-ai-bundle` | – | All of the above (`pom` packaging, depend on it with `<type>pom</type>`) |

An extension that replaces beans of the AI Agent connector depends on `connector-aiagent`, which
brings the API, model, tools schema and common libraries. It does not bring the Ad-hoc tools schema
connector. Add `connector-ad-hoc-tools-schema`, or use the bundle, when processes use that connector. An extension that only implements an
extension point can depend on `aiagent-api` alone. The MCP and A2A modules are separate
dependencies. A custom runtime that runs all agentic AI connectors, like the previous
`connector-agentic-ai` dependency did, depends on the bundle:

```xml
<dependency>
  <groupId>io.camunda.connector.agenticai</groupId>
  <artifactId>agentic-ai-bundle</artifactId>
  <version>${version.connectors}</version>
  <type>pom</type>
</dependency>
```

#### Moved and renamed classes

| 8.10 (`io.camunda.connector.agenticai`)                                      | 8.11 (`io.camunda.connector.agenticai`)        |
| ---------------------------------------------------------------------------- | ---------------------------------------------- |
| `adhoctoolsschema.schema.AdHocToolsSchemaResolver(Impl)`, `AdHocToolSchemaGenerator(Impl)`, `AdHocToolSchemaGenerationException` | `tools.schema.*` |
| `adhoctoolsschema.processdefinition.*`                                       | `tools.schema.processdefinition.*`             |
| `adhoctoolsschema.model.AdHocToolsSchemaRequest`, `AdHocToolsSchemaResponse` | `tools.schema.model.*`                         |
| `a2a.client.agentic.tool.*`                                                  | `a2a.integration.*`                            |
| `a2a.client.agentic.tool.configuration.A2aClientAgenticToolConfiguration`    | `a2a.integration.configuration.A2aClientAgenticToolAutoConfiguration` |
| `mcp.discovery.*`                                                            | `mcp.integration.*`                            |
| `mcp.discovery.configuration.McpDiscoveryConfiguration`                      | `mcp.integration.configuration.McpClientAgenticToolAutoConfiguration` |
| `aiagent.tool`: `GatewayToolHandler`, `GatewayToolCallTransformer`, `GatewayToolDefinitionUpdates`, `GatewayToolDiscoveryInitiationResult`, `GatewayToolDiscoveryResult`; `adhoctoolsschema.schema`: `GatewayToolDefinitionResolver`, `TypePropertyBasedGatewayToolDefinitionResolver` | `aiagent.api.tool.*` |
| `aiagent.chatmodel`: `ChatModel`, `ChatModelFactory`, `ChatRequest`, `ChatResult`, `ChatModelRejectedException`, `ContentFilteredException`, `ContextWindowExceededException`, `GuardrailInterventionException` | `aiagent.api.chatmodel.*` |
| `aiagent.memory.conversation`: `ConversationStore`, `ConversationSession`, `ConversationLoadResult`, `ConversationStoreRequest`; `aiagent.memory`: `ConversationSnapshot` | `aiagent.api.conversation.*` |
| `aiagent.systemprompt`: `SystemPromptContributor`                            | `aiagent.api.systemprompt.*`                   |
| `aiagent.agent`: `ContentTreeDocumentWalker`                                 | removed, see [Gateway tool handlers](#gateway-tool-handlers) |
| `aiagent.chatmodel`: `ChatModelConfiguration`                                | `aiagent.model.chatmodel.*`                    |
| `aiagent.memory.conversation`: `ConversationContext`                       | `aiagent.model.conversation.*`                 |
| `adhoctoolsschema.model`: `AdHocToolElement`, `AdHocToolElementParameter`    | `aiagent.model.tool.*`                         |
| `aiagent.model.request`: `AgentSubProcessRequestData`, `AgentSubProcessResponseConfiguration`, `AgentSubProcessV1Request`, `AgentSubProcessV2Request`, `AgentTaskRequestData`, `AgentTaskResponseConfiguration`, `AgentTaskV1Request`, `AgentTaskV2Request`, `MemoryStorageTemplateConfiguration`, `MemoryTemplateConfiguration`, `ToolsConfiguration`, `V1ToV2ProviderConfigurationMapper(Impl)` | `aiagent.request.*` |
| `aiagent.model.request.v1.*`                                                 | `aiagent.request.v1.*`                         |
| `aiagent.model.request.v1.shared.TimeoutConfiguration`                       | `aiagent.request.shared.TimeoutConfiguration`  |
| `aiagent.model.request.v1.shared.HttpUrl`                                    | `common.validation.HttpUrl`                    |
| `aiagent.model.request.v2.*`                                                 | `aiagent.request.v2.*`                         |
| `aiagent.model`: `AgentConversation`, `AgentConversationTurn`, `TurnReconstructor`, `PreviousConversation`, `AgentInput` | `aiagent.conversation.*` |
| `aiagent.model`: `AgentResponse`, `AgentSubProcessResponse`, `AgentTaskExecutionContext`, `AgentSubProcessExecutionContext` | `aiagent.agent.*` |
| `aiagent.model.document.DocumentHandle`, `aiagent.model.message.DocumentReferenceXmlTag` | `aiagent.document.*`               |
| `aiagent.model.tool.ToolCallProcessVariable`                                 | `aiagent.tool.ToolCallProcessVariable`         |
| `aiagent.model.versioning.*`                                                 | `aiagent.memory.versioning.*`                  |
| `aiagent.util.JacksonExceptionMessageExtractor`                              | `common.json.JacksonExceptionMessageExtractor` |
| `autoconfigure`: `AgenticAiConnectorsAutoConfiguration`, `AgenticAiConnectorsConfigurationProperties` | `aiagent.configuration.*` |
| `mcp.McpClientErrorCodes`                                                    | `mcp.client.McpClientErrorCodes`               |
| `AgenticAiConnectorsConfigurationProperties.RetriesProperties`               | `common.retry.RetriesProperties`               |
| `AgenticAiConnectorsConfigurationProperties.HttpProperties`                  | `common.configuration.AgenticAiHttpProperties` |
| `AgenticAiConnectorsConfigurationProperties.ToolsProperties`                 | `tools.schema.configuration.ToolsSchemaProperties` |
| `common.AgenticAiRecord`                                                     | `common.annotation.AgenticAiRecord`            |
| `common.AgenticAiHttpProxySupport`                                           | `common.http.AgenticAiHttpProxySupport`        |
| `common.JsonSchemaConstants`                                                 | `common.jsonschema.JsonSchemaConstants`        |
| `common.util`: `ObjectMapperConstants`, `FeelOffsetDateTimeParser`, `FeelOffsetDateTimeSerializer`, `FeelOffsetDateTimeDeserializer` | `common.json.*`                                |
| `common.util.retry.*`                                                        | `common.retry.*`                               |
| `common.util.BpmnUtils`                                                      | `tools.schema.processdefinition.BpmnUtils`     |
| `a2a.client.common.convert.A2aPartToContentConverter(Impl)`                  | `a2a.client.common.convert.A2aPartConverter(Impl)` |
| `common.AgenticAiHttpProxySupport` AWS SDK methods (`createAwsHttpClientBuilder`, `createAwsAsyncHttpClientBuilder`) | `aiagent.proxy.aws.AwsSdkHttpProxySupport` (`httpClientBuilder`, `asyncHttpClientBuilder`), a separate bean |
| `common.AgenticAiHttpProxySupport.azureProxyOptions`                         | `aiagent.proxy.azure.AzureHttpProxySupport.proxyOptions`, a separate bean |
| `common.AgenticAiHttpProxySupport.defaultGoogleGenAiBaseUrl`                 | Google GenAI base URL helper of the Gemini provider (`aiagent.chatmodel.provider.gemini`) |
| `aiagent.agentinstance.AgentInstanceKey`                                     | `aiagent.model.AgentInstanceKey`               |

`AgenticAiConnectorsConfigurationProperties` keeps only the `aiagent` properties.

`AgentMetadata.agentInstanceKey` is an `AgentInstanceKey` (still persisted as a plain number) instead of a
`Long`. `AgentInstanceKey.from(AgentMetadata)` is removed: read `metadata.agentInstanceKey()`.

A2A messages and artifacts (`A2aMessage.contents()`, `A2aArtifact.contents()`) hold `A2aPart`
records (`A2aTextPart`, `A2aDataPart`, `A2aDocumentPart` in `a2a.client.common.model.part`) instead of the AI Agent message content
types. The serialized JSON is unchanged.

#### Memory and custom provider configuration

- `aiagent.model.request.MemoryConfiguration` is an interface. The element template record is
  `MemoryTemplateConfiguration`.
- `aiagent.model.request.MemoryStorageConfiguration` is renamed to
  `MemoryStorageTemplateConfiguration`. Its nested records keep their names.
- New interfaces `ConversationStoreConfiguration` and `CustomConversationStoreConfiguration` in
  `aiagent.model.request`. `MemoryConfiguration.storage()` returns a `ConversationStoreConfiguration`.
  A custom store reads its parameters through `CustomConversationStoreConfiguration` instead of
  casting to the template record.
- New interface `aiagent.model.chatmodel.CustomChatModelConfiguration`, implemented by
  `CustomProviderConfiguration`. A custom `ChatModelFactory` can match and read its configuration
  through the interface.

#### Conversation context subtypes

`ConversationContext` subtypes are discovered with `java.util.ServiceLoader`. Annotate the custom
context with `@JsonTypeName`, list it in an implementation of
`aiagent.model.conversation.ConversationContextSubtypes`, and register that implementation in
`META-INF/services/io.camunda.connector.agenticai.aiagent.model.conversation.ConversationContextSubtypes`.
Registering the subtype on the runtime's `ObjectMapper` beans, as described for 8.10, still works.

#### Auto-configuration

`AgenticAiConnectorsAutoConfiguration` keeps only the AI Agent beans. The other beans moved to
auto-configurations of their own modules:

| Beans                                                        | Auto-configuration                         |
| ------------------------------------------------------------ | ------------------------------------------ |
| HTTP proxy support                                           | `AgenticAiCommonAutoConfiguration`         |
| Tools schema resolution, process definition lookup           | `AgenticAiToolsSchemaAutoConfiguration`    |
| Ad-hoc tools schema connector                                | `AdHocToolsSchemaConnectorAutoConfiguration` |
| MCP client connectors                                        | `McpClientAutoConfiguration`               |
| MCP gateway tool integration                                 | `McpClientAgenticToolAutoConfiguration`    |
| A2A client connectors                                        | `A2aClientAutoConfiguration`               |
| A2A gateway tool integration                                 | `A2aClientAgenticToolAutoConfiguration`    |

Bean names, conditions and property names are unchanged, except for the
[MCP gateway tool property](#mcp-gateway-tool-property). To exclude an auto-configuration by name,
for example with `spring.autoconfigure.exclude`, use the new class names.

The beans of the outbound connector functions of the MCP Client, MCP Remote Client, A2A Client and
ad-hoc tools schema connectors are prototype-scoped, like the AI Agent functions. A custom bean that
replaces one of them must be prototype-scoped too.

### MCP gateway tool property

The property that disables the MCP Client connectors as AI Agent tools follows the naming of the
A2A Client connector:

| 8.10                                                | 8.11                                                          |
| --------------------------------------------------- | ------------------------------------------------------------- |
| `camunda.connector.agenticai.mcp.discovery.enabled` | `camunda.connector.agenticai.mcp.client.agentic.tool.enabled` |

The old property is a deprecated alias and will be removed in a future release. Setting either
property to `false` disables the MCP Client connectors as AI Agent tools. The runtime logs a warning
at startup while the old property is set. Replace it with the new property.

### Server URL validation

The MCP and A2A server URLs must be HTTP or HTTPS URLs (`common.validation.HttpUrl`):

- The `url` of the MCP Remote Client connector (Streamable HTTP and SSE).
- The `http.url` and `sse.url` of MCP clients configured in the runtime properties
  (`camunda.connector.agenticai.mcp.client.clients`).
- The A2A server URL of the A2A Client connectors.

A URL without the `http://` or `https://` scheme fails the validation. A runtime with such an MCP
client in its properties does not start.

### Turn input composer and response handler

`AgentConversationTurnInputComposer`:

- `compose(configuration, agentContext, previousConversation, agentInput)` is replaced by two steps.
  `resolve(configuration, agentContext, documentHandling, previousConversation, agentInput)` resolves only the results of
  the process tool calls of the previous turn and returns a `CompositionResult`.
  `assemble(CompositionResult.Ready)` builds the input of the next turn and returns a `TurnInput`.
  Between the two, the request handler produces the tool call results of the local tool calls (calls of runtime tools and
  rejected calls) and adds them to the `Ready`. The composer executes no tool.
- `CompositionResult` has the variants `Deferred`, `NoInput` and `Ready`. `NextTurn` is removed; its messages are in
  `TurnInput`, with the documents that enter the conversation with it and the response documents the runtime tool results
  select, and the `properties` entries that the gateway tool handlers changed (`TurnInput.properties`); the request handler adds its documents and sets these entries in the agent context it persists (`TurnInput.agentContextWithDocuments`). `Ready` holds the agent context, the `DocumentHandling` that `resolve` was called with, the tool calls of the previous turn and their results as a `ToolCallBatch`, the user prompt
  of a turn without tool call results, the event messages, and the changes of the `properties` entries (`propertyChanges`). `Deferred.arrivedEntries` holds only the entries of the
  results that arrived from the process, in their stored form and with their documents.

`AgentResponseHandler.createResponse(AgentConversation)` keeps its signature. The tool calls of the response must be the
process tool calls of the last turn (`AgentConversationTurn.processToolCalls()`): the agent produces the tool call
results of the other calls (`AgentConversationTurn.localToolCalls()`) itself and never hands them to the process. The
response carries the Camunda document references in place of the document handles in the arguments of these calls
(`DocumentParameterResolver.resolveArguments` with the tool definition of the agent context), and the stored assistant message keeps the arguments as the model sent
them. The constructor of `AgentResponseHandlerImpl` takes the `DocumentParameterResolver`, a bean of the
auto-configuration.

`ToolCallResultsInputBuilder` builds the tool call result message and the messages that follow it from the results of a
`ToolCallBatch`, for the composer, whose constructor takes it after the `GatewayToolHandlerRegistry`. Both are beans of
the auto-configuration. It returns the documents of the results and the response documents they select in the
`TurnInput`, which the caller adds to its agent context with `TurnInput.agentContextWithDocuments`, and it applies the effects that add content (see
"Runtime tools and tool names"). It fails the job for an effect that names a document that is neither known when the
batch starts nor returned by the result.

Migration: extend `AgentConversationTurnInputComposerImpl` and `AgentResponseHandlerImpl` and override only what you
change. If you implement the composer interface directly, replace `compose` with `resolve` and `assemble`. If you
implement the response handler interface directly, hand only the process tool calls to the process and resolve their document parameters.

### Gateway tool handlers

`GatewayToolHandler.extractDocuments(ToolCallResult)` is removed, and so is `ContentTreeDocumentWalker`, the class that
served as its default and that gateway tool handlers could call for raw subtrees. Nothing replaces them: the agent finds
the documents of a result itself ([ADR 030](adr/030-documents-of-gateway-tool-results-without-the-feature.md)). It
finds every `Document` in the content that `transformToolCallResults` sets, at any depth and also inside typed records. An instance with the `documents` feature already
did so; an instance without it now does too, with the same traversal (`DocumentMarkerCodec.documents`).

The replaceable bean `aiAgentToolCallResultDocumentExtractor` (`ToolCallResultDocumentExtractor`) is removed. A custom bean
of that type is no longer used and a replacement of `aiAgentToolCallResultDocumentExtractor` no longer takes effect.
`DocumentHandlingResolver`, new in 8.11, takes the `GatewayToolHandlerRegistry` in its constructor instead of it.

Behavior of an agent instance without the `documents` feature (created by a v1 connector, an element without document
references, or before 8.11):

- A document nested in MCP object content, in an A2A data part or in the typed content of a custom handler is found. A
  Camunda document is sent to the model as content, as a nested document of a process tool result already is, without a
  content check.
- In the result of a tool that a gateway tool handler manages, only Camunda documents are found. A document with an
  external or an inline reference there stays reference JSON in the result, with no tag, no content and no download.
  Process tool results that no handler manages, runtime tool results and events keep accepting every kind of document.

Migration: remove `extractDocuments` from a custom handler and set the documents in the content that
`transformToolCallResults` returns, in a type that Jackson can serialize. Replace a call of
`ContentTreeDocumentWalker.extractDocumentsFromContent` with your own traversal. A replacement of `DocumentMarkerCodec`
keeps `documents` returning the documents that `mark` finds, in the same order. A handler whose typed content holds a
`Document` needs no extra code for an instance with the feature, as long as Jackson can serialize the content.

The registry has no name-based fallback anymore. The owner of a tool is the `metadata.gateway` of its stored
`ToolDefinition` now ([ADR 032](adr/032-gateway-tool-ownership-in-tool-definition-metadata.md)), and every lookup reads
only that metadata. A tool definition without it is a tool of the process, whatever its name.
`GatewayToolHandler.isGatewayManaged(String)` and `GatewayToolHandler.resolveElementId(String)` are removed.

Migration:

- Remove `isGatewayManaged` and `resolveElementId` from a custom handler. The owner of a tool is its `metadata.gateway`,
  which the agent writes from what `handleToolDiscoveryResults` returns.
- `GatewayToolHandler.handleToolDiscoveryResults` returns `List<DiscoveredGatewayTool>` instead of
  `List<ToolDefinition>`. Return each tool with the BPMN element id that it comes from and a `ToolDefinition` without
  gateway metadata. The agent writes `metadata.gateway` with the `type()` of the handler and the element id into the
  stored definition, and replaces a `gateway` entry that the definition carries. Other metadata stays.
- Find the owner of a tool call in `transformToolCalls` with the `metadata.gateway` of the tool definition in the agent
  context (`AgentContext.toolDefinition(name)`), not with the name.
- A new default method, `elementIdFromToolName(String)`, returns empty. Implement it only if agents that were started
  before 8.11 use the handler: it returns the element ID that the handler's tool name carries, or empty when the name is
  not one of its names. The agent calls it once per stored tool definition without metadata, when it loads the stored
  agent context, and writes the result into the metadata. The agent context stays unchanged otherwise: no schema version
  change and no stored marker.
- A stored tool definition without metadata whose name is not the element ID of a tool of the process, and that no
  handler claims or that more than one handler claims, raises the incident `GATEWAY_TOOL_OWNER_NOT_FOUND`. Restore the
  tool element in the process, or implement `elementIdFromToolName` in the custom handler that provided the tool.
  On a job after a process instance migration, a name that no handler claims is left to the migration check, which
  reports `MIGRATION_MISSING_TOOLS` as before.

A handler keeps its state in one place, the entry of the agent context `properties` under its `type()`, a
`Map<String, Object>`, and only the agent writes it, from values that the handler returns. Every returned value is the
whole new entry, and the agent replaces the entry with it
([Agent Context Properties](architecture/extension-points.md#agent-context-properties)).

- `GatewayToolDiscoveryInitiationResult` carries the `state` of the handler, a map or null, instead of an
  `AgentContext`, next to the discovery tool calls. A map, also an empty one, replaces the entry, and null keeps the
  entry as it is. A handler can no longer write another key
  of the agent context during the tool discovery. `GatewayToolHandlerRegistry.initiateToolDiscovery` returns the new
  `GatewayToolDiscovery`, the agent context with the state of each handler written under its type and the
  discovery tool calls of all handlers, so a replacement of `aiAgentGatewayToolHandlerRegistry` that does not extend
  `GatewayToolHandlerRegistryImpl` returns it too.
- The built-in handlers keep their client element ids under `properties.mcpClient.elementIds` and
  `properties.a2aClient.elementIds` instead of `properties.mcpClients` and `properties.a2aClients`. Code that reads the
  former keys reads the new entries instead.
- A new default method, `GatewayToolHandler.upgradeStoredState(AgentContext)`, returns no state. Implement it
  only if agents started before 8.11 stored the state of the handler under other keys: it builds the state from these
  properties and returns it as a `StoredStateUpgrade` with the keys that the state replaces (`replacedKeys`). On every job
  with a stored agent context, before anything reads it, the agent asks each handler whose entry `properties[type()]`
  is missing with the context as stored, removes the replaced keys of all upgrades and then writes each returned state
  under its `type()`. The MCP and A2A handlers return
  their ids from `mcpClients` and `a2aClients`, so agents started before 8.11 keep working, also one that is stored
  while the tool discovery is running and a process instance migration. The agent context stays unchanged otherwise: no
  schema version change and no stored marker.
- `GatewayToolHandlerRegistry` gains `withUpgradedHandlerStates(AgentContext)`, which asks the handlers this way. A
  replacement of `aiAgentGatewayToolHandlerRegistry` that does not extend `GatewayToolHandlerRegistryImpl` implements it.
- `McpClientGatewayToolHandler.PROPERTY_MCP_CLIENTS` is removed.

Two new default methods, `GatewayToolHandler.admitTurnToolCalls` and `GatewayToolHandler.updatedStateAfterTurn`, admit
every call and change no state, so a custom handler needs no change
([Gateway Tool Handler Interface](architecture/extension-points.md#gateway-tool-handler-interface)). The
`GatewayToolHandlerRegistry` interface gains the matching methods, `admitTurnToolCalls` and `updatedStatesAfterTurn`, so
a replacement of `aiAgentGatewayToolHandlerRegistry` that does not extend `GatewayToolHandlerRegistryImpl` implements
them too.

### Agent instance client and mappers

- `AgentInstanceClient.applyTurnStart` takes the history view of the input messages of the turn, a `List<Message>`,
  right after the agent instance key, and writes it instead of the input messages of the turn. The request handler
  renders it with `DocumentHandling.historyView`: for an agent instance that tracks its documents every document is its
  handle followed by its document block, for one that does not the view is the stored message. The client reads no
  document setting and renders no document.
- `AgentInstanceClient.applyToolCallResults` takes the history view of the results, a `List<ToolCallResultContent>`,
  instead of `List<ToolCallResult>`, rendered the same way.
- `AgentInstanceClient.applyTurnCompletion` and `applyToolCallResults` take the `AgentConfiguration` right after the
  execution context. Its tool definitions name the BPMN element of each call.
- `AgentInstanceHistoryMapper.inputHistoryItems` and `assistantToolCalls` take the tool definitions of the agent, for
  the same reason; `inputHistoryItems` maps the history view of a message. `AgentInstanceToolMapper` keeps its API.
  A runtime tool, decided by `ToolDefinition.kind()`, and a local tool call and its result, decided by
  `ToolCall.isLocal()` (a runtime tool call or a rejected call), are reported without an element id.

Migration: if you implement or decorate `AgentInstanceClient.applyTurnCompletion` or `applyToolCallResults`, take the
`AgentConfiguration` too. If you implement or decorate `applyTurnStart` or `applyToolCallResults`, write the
history view you get; to build one yourself, call `DocumentHandling.historyView` with the messages, or convert a
`ToolCallResult` with `ToolCallResultContent.from(result)` for an agent instance that does not track its documents. Most
extensions should keep `CamundaAgentInstanceClient` and the mappers and decorate them instead.

### Replaceable bean constructors

The constructors of `AgentTaskRequestHandler` and `AgentSubProcessRequestHandler` (and `BaseAgentRequestHandler`) take
`RuntimeTools`, `ToolCallAdmission`, `LocalToolCallExecutor` and `DocumentHandlingResolver`. The constructor of
`ToolCallAdmission` takes the `DocumentParameterResolver`, the `GatewayToolHandlerRegistry` and whether to check the
arguments of a call against the input schema of its tool. The constructor of
`LocalToolCallExecutor` takes `RuntimeTools`. The runtime tools restore documents with the document factory of the job (`AgentExecutionContext.documentFactory()`),
never with a `DocumentFactory` bean. The
auto-configuration provides these beans and the two built-in runtime tools, each `@ConditionalOnMissingBean`. A custom bean
built with `new` needs the extra arguments; inject them as beans.

The constructors of the AI Agent connector functions take the execution context factory of their flavor and the
request handler:

- `AgentTaskV1Function(ProcessDefinitionAdHocToolElementsResolver, AgentTaskRequestHandler, V1ToV2ProviderConfigurationMapper, boolean)`
  is now `AgentTaskV1Function(AgentTaskExecutionContextFactory, AgentTaskRequestHandler)`.
- `AgentTaskV2Function(ProcessDefinitionAdHocToolElementsResolver, AgentTaskRequestHandler)` is now
  `AgentTaskV2Function(AgentTaskExecutionContextFactory, AgentTaskRequestHandler)`.
- `AgentSubProcessV1Function(AgentSubProcessRequestHandler, V1ToV2ProviderConfigurationMapper, boolean)` is now
  `AgentSubProcessV1Function(AgentSubProcessExecutionContextFactory, AgentSubProcessRequestHandler)`.
- `AgentSubProcessV2Function(AgentSubProcessRequestHandler)` is now
  `AgentSubProcessV2Function(AgentSubProcessExecutionContextFactory, AgentSubProcessRequestHandler)`.

The auto-configuration provides the `aiAgentExecutionContextFactory` bean of type `AgentExecutionContextFactory`. It
implements both interfaces. It maps the v1 provider configuration of a v1 request to its v2 equivalent.
A bean of either interface replaces it, so each enabled flavor needs a bean of its interface. Migration: in a custom function
bean, inject the `AgentTaskExecutionContextFactory` or `AgentSubProcessExecutionContextFactory` bean.

### Conversation window

`AgentConversation.window(int size)` keeps its signature. The request handler hands the snapshot to
`DocumentHandling.forModel(snapshot, agentContext, documentFactory)` before it calls the model, with the document factory
of the job.
`AgentConversation.nextRuntimeToolRound` takes the `AgentContext` the next round continues with as a second parameter.

### Tool call error flag

The agent flags the result of a rejected call and the result of a runtime tool error as a tool call error. An agent on the
Anthropic provider (all its backends) sends these results with `is_error: true` in the `tool_result` block. A process tool
result with the top-level key `toolCallError: true` is sent the same way. Other
providers send the text as before. Before, no result carried `is_error`.

Migration: none needed, unless an output mapping sets the top-level key `toolCallError` to a value that reads as a
flag (see [Persisted data](#persisted-data-8-11)). A model may now treat these results as errors more clearly than
before. The flag is stored as the key `toolCallError` of the tool call result, and an older runtime ignores it.

`ToolCallResult` and `ToolCallResultContent` have the record component `error` before `properties`, `false` by
default, so a canonical constructor call or a record deconstruction pattern no longer compiles. Migration: use the
builder.

### Runtime tools and tool names

- Agent instances created by a v2 connector from 8.11 on have the `runtimeTools` feature. Those with the
  `documents` feature are also offered the built-in runtime tools `c8__load_document` and
  `c8__return_document`, which the agent runs itself. An
  agent job fails with the error code `TOOL_NAME_CONFLICT` when two of its tools have the same name, for example a tool
  of the process and an enabled runtime tool; a runtime tool that is not enabled reserves no name. The same check runs
  when a process instance migration merges the tools. Give the runtime tools of your own runtime
  a name with a prefix of your own. The prefix `c8__` is for the tools the connector ships; no prefix is checked or
  reserved, only the exact name. Agent instances without the `documents` feature are offered neither built-in
  tool, so the two names stay free in their processes. Agent instances created before, and new instances of the
  deprecated v1 connectors, keep their behavior: they are offered no runtime tool, so no runtime tool name conflicts.
  An agent instance whose stored tools already had a duplicate name, for example a process element named like an MCP
  tool, now fails with this code. Such a state already misrouted calls before.
- Behavior change for every agent instance, with or without the `runtimeTools` feature, in both flavors: every tool call
  is matched against the tools offered in the job. A call of a tool name that is not offered, for example a name the model
  invented, no longer reaches the process. The agent rejects it once, when the model response arrives, and adds the tool
  call result `The tool '<name>' does not exist.` in the same job (when the message has no process call) and calls the
  model again; the process activates no element for it. Before, an agent instance without the feature handed such a
  call to the process, which never returned a result for it, and the instance waited for a result forever, without an
  incident.
  This is a deliberate exception to gating a change of the persisted shape on the feature.
- To add a tool of your own, implement `RuntimeTool` (`definition`, `isEnabled(RuntimeToolContext)`,
  `call(RuntimeToolContext, RuntimeToolCall)`) and expose it as a Spring bean (see
  [Add a runtime tool](architecture/extension-points.md#add-a-runtime-tool)). The `RuntimeToolContext` holds the job
  (`jobContext()`), the agent instance key (`agentInstanceKey()`), the features of the instance (`supports(String)`), the `Document` of the connector SDK for a document the agent knows when the batch of calls starts
  (`document(AgentDocumentId)`) and the document factory of the job (`documentFactory()`), see
  [ADR 027](adr/027-runtime-tool-context.md). A tool can return documents in its result, which an agent instance with the `documents`
  feature registers after all calls of the message ran. Use a vendor-specific name prefix. `RuntimeToolResult` is sealed (`Success` and `Error`); a `Success` can
  ask the agent to add the content of a known document to the request that follows the tool results
  (`ToolCallEffect.addDocumentContent(AgentDocumentId)`) or to select a known document for the final
  response (`ToolCallEffect.selectResponseDocument(key, AgentDocumentId, description)`); `withEffect` adds such a variant of the sealed
  `ToolCallEffect`, listed by `Success.effects()`, which the agent applies after all calls of the message ran, in call
  order. The content effect adds the content without a check of the type or the size of the document. The agent
  also appends, after the content a result returned, the handle of each document whose content the result asks for, and
  adds the content in a message after the tool results; a tool needs no text of its own for it. An error result has no effects. A result holds a document as the `Document` of the connector SDK:
  an `AgentDocument` in a result, and an effect that names a document neither known to the agent nor returned by the
  result, fail the job; data in a result that looks like a document marker stays data.
  The runtime tool SPI is marked `@Experimental` in 8.11 and may change in a minor release. A
  rejected call gets an error result from the agent, and a call of a runtime tool that is not enabled when it is
  executed gets an error result from `RuntimeTools`; neither goes to the process.
- The tool list of the `CONFIGURATION` agent instance history item holds the process tools and the enabled runtime
  tools.

### Tool call argument check

The agent checks the arguments of each tool call against the input schema of the tool, for tools of the process,
runtime tools and gateway tools (MCP, A2A), also in agent instances that started before the upgrade. A `fromAi` schema is
enforced in full, including `required`, `enum`, `pattern` and `minimum`. A call that breaks the schema is rejected, the
model reads the rejection as the result of the call and can call the tool again, and the tool does not run. A `fromAi`
parameter without a type has the type `string`, so a number or a boolean for it is rejected. A `null` for an optional
parameter passes, a number with a zero fraction passes an integer schema, and `format` is not checked.

When the model calls a tool whose input schema does not compile, such as a schema with an invalid `pattern`, a `$ref`
to a resource outside the schema or an unknown `$schema`, the job fails with `TOOL_INPUT_SCHEMA_INVALID`.

Migration: fix the schema of the tool (the `fromAi` definition, the MCP server or the runtime tool). Running instances
keep the tool definitions stored in their agent context, so a fixed schema reaches them only through a process instance
migration (process tool); for a gateway tool schema that does not compile, the way out is to turn the check off. To turn
the check off for a runtime, set `camunda.connector.agenticai.aiagent.tool-argument-validation.enabled=false`; the
runtime then logs a warning at startup.

A call whose arguments the model sent as text that is not one JSON object is also rejected, in every agent instance. This
includes text that earlier versions accepted: an array with one object, and text after the object. The call does not
run, and the model reads the rejection as the result of the call. This rejection is not part of the check above, so the
property does not turn it off.

### Model classes

- `AgentExecutionContext` has the method `newInstanceFeatures()`: the agent instance features that a new agent instance
  of the execution gets. Migration: a custom implementation returns an empty list for the 8.10 behavior.
- `AgentExecutionContext` has the method `documentFactory()`: the document factory of the job, which resolves and
  creates documents in the document store of the physical tenant of the job. The constructors of
  `AgentSubProcessExecutionContext` and `AgentTaskExecutionContext` take it after the `JobContext`. Migration: a custom
  implementation returns the `OutboundConnectorContext` of the job, which is a `DocumentFactory`.
- The constructors of `AgentTaskExecutionContext` and `AgentSubProcessExecutionContext` that take an
  `AgentTaskV1Request` or an `AgentSubProcessV1Request` are removed. Migration: call the remaining constructor with the
  request data and the chat model configuration.
- `AgentConfiguration` has the component `documents`, a `DocumentsConfiguration`: whether a new agent instance tracks its
  documents (`references`) and the delivery of the documents of the user prompt (`userPromptDelivery`).
  `AgentTaskRequestData` and `AgentSubProcessRequestData` have the component `documents` before `memory`. Migration:
  the `AgentConfiguration` constructor with seven arguments, or `DocumentsConfiguration.REFERENCES_OFF`, keeps the 8.10
  behavior.
- `AgentInput.UserPrompt`, a record without a builder, has the `DocumentDelivery` of the user prompt as its third
  component, and `AgentInput.from` takes it after the `UserPromptConfiguration`. Migration: pass
  `DocumentDelivery.CONTENT`, the content of every document, for the 8.10 behavior.
- `AgentToolsResolver.loadAdHocToolsSchema` takes only the `AgentExecutionContext`; the `AgentContext` argument is
  removed. Migration: drop the argument.
- New record components, so a canonical constructor call or a record deconstruction pattern no longer compiles. Use the
  builder, or for `ToolCall` the constructors with three or four arguments and for `ToolDefinition` the constructors with
  three or four arguments: `AgentContext` (`documents`, the `AgentDocuments`, `features`, a list, and, as its last component,
  `responseDocuments`, a list of selections with a `key`), `AgentResponse` and `AgentSubProcessResponse` (`responseDocuments`, a map by key; the order of its
  entries is not specified), `ToolCall` (`kind`, a `ToolKind`: `PROCESS` or `RUNTIME`, `PROCESS`
  by default, and `rejection`, an optional error text, none by default; the canonical constructor has the six components
  `id`, `name`, `arguments`, `metadata`, `kind` and `rejection`) and `ToolDefinition` (`kind`, `PROCESS` by default; a
  runtime tool declares `RUNTIME`, for example with `ToolDefinition.runtime(...)`; and, as its last component,
  `metadata`, a map that is `null` for a tool of the process and for a runtime tool, and holds the `gateway` of a tool
  that a gateway tool handler defines). The agent sets the kind and the
  rejection of the tool calls of an assistant message once, when it receives the message. A chat model can set the
  rejection of a call before, for arguments that are not a JSON object, and the agent keeps it for an offered tool. `ToolCall.resultSource()`
  (`PROCESS`, `RUNTIME` or `REJECTED`) and `ToolCall.isLocal()` derive who produces the tool call result; neither is
  written to JSON.
- For an agent instance with the `documents` feature, documents reach a chat model provider differently. A user prompt
  document goes out as its handle with the delivery `reference`, and as content with the delivery `content`. A document in a tool result is text, its handle, instead of a `DocumentContent` or
  the reference JSON, and the content of a document follows in a user message only when the model loaded it with
  `c8__load_document`. A custom `ChatModel` that handles `DocumentContent` in tool results
  therefore sees text for these instances; instances without the feature, also the new instances of the v1 connectors,
  keep the earlier form.
- New in the model: `AgentDocumentId`, the value type of a document id (persisted as a plain string), used by the agent
  documents and the document markers. The id is `doc_` followed by 12 lowercase hex characters derived from the
  identity of the document (the store and the id in the store of a Camunda document), so it is no longer the id of the
  document in its store.
  `AgentDocumentMarker` (JSON `{"type":"camunda.agenticai.documentMarker","id":…}`) holds the `AgentDocumentId` and the
  `delivery`; the file name, content type and size the model reads are those of the agent document of the id, and the
  `AgentDocumentHandle` (JSON, see below) is built from it. `ReservedTypeLiteral` wraps an incoming object whose `type`
  is reserved. `Content` keeps its 8.10 subtypes; `DocumentContent` stays the content of a new document.
- New in the model: `aiagent.model.document.AgentDocumentHandle`, the JSON object the model reads for a document of an agent
  instance with the `documents` feature, `{"type":"camunda.agenticai.documentHandle","id":"doc_…","fileName":…,"contentType":…,"size":…}`
  (the keys in this order, absent values omitted, no origin). It replaces the XML tag `<doc id="…" … />` for these
  instances; instances without the feature keep the XML tag. A custom `ChatModel` sees the handle as the text of a
  `TextContent`.
- Removed: `aiagent.document.DocumentHandle` (see the [module split](#module-split)), whose `idFor` derived the id.
  Derive the id of a document with `AgentDocumentId.of(Document)` or `AgentDocumentId.of(DocumentReference)`; the id has
  the format described above.
- New in the libraries: the persisted document state (`AgentDocuments`, `AgentDocument`, the sealed `AgentDocumentOrigin`,
  persisted with the discriminator `type`: `user_message`, `event` or `tool_call`, and `ResponseDocumentSelection`, a
  document selected for the final response) is in `aiagent.model.document` of `aiagent-model`, which depends on the
  `jackson-datatype-document` library of the connector SDK for the document reference, and the runtime tool SPI (`RuntimeTool`, `RuntimeToolCall`,
  `RuntimeToolContext`, `RuntimeToolResult`, `ToolCallEffect`, `RuntimeToolException`) are in `aiagent.api.tool` of `aiagent-api`. A
  `RuntimeToolExecution` carries the `RuntimeToolResult` the tool returned (`result()`); the
  tool call result that becomes part of the conversation is `toolCallResult()`.

<a id="persisted-data-8-11"></a>

### Persisted data

- The schema version of the agent context is 2 (`AgentContext.CURRENT_SCHEMA_VERSION`). 8.11 upgrades state written by
  8.10 when it loads it. Rolling back to 8.10 after 8.11 wrote the agent context is not supported: an 8.10 runtime fails
  on state with a newer schema version, so existing agent jobs can fail.
- The configuration fingerprint, the id of the `CONFIGURATION` agent instance history item, is computed differently: it is a
  SHA-256 over a JSON serialization of the configuration. Every running agent instance, also one created before 8.11, writes
  one additional `CONFIGURATION` history item on its first job after the upgrade.
- `AgentContext` gains `documents` (the agent documents) and `responseDocuments`. A missing field binds to its empty
  value, so state written by 8.10 loads unchanged.
- A `ToolCall` of a stored assistant message carries `kind` and `rejection`, also in an agent instance created before 8.11
  and without the `runtimeTools` feature. `kind` is the kind of the tool the call names; a call of a tool name that is not
  offered, or of a tool of either kind whose document parameter is not the handle of a known document (only with the `documents`
  feature), gets a `rejection`, the error text that is its tool call result; a call of a name that is not offered keeps the kind `PROCESS`, any
  other rejected call keeps the kind of its tool. The JSON holds `kind`
  only for a call of a runtime tool and `rejection` only when set, and a missing value reads as `PROCESS` and as none, so
  state written by 8.10 loads unchanged. The agent never computes them again, so a custom `ConversationStore` must keep
  them: a store that drops them turns a runtime tool call or a rejected call into a process tool call that never gets a
  result. Serializing the `ToolCall` record with Jackson keeps them.
- A new process tool result reads its top-level key `toolCallError` as a flag when the value reads as one. A JSON
  boolean, an integer (`true` when not zero) and the strings `true` and `false` (in lower, title or upper case, after
  trimming) read as a flag, and `null` reads as not flagged. Any other value, such as an object, a decimal number or the
  string `"boom"`, is dropped and logged at debug level. 8.10 kept any value of this key in `properties`. A tool call result that
  8.10 stored is never flagged: its `toolCallError` is dropped on read, in the in-process, Camunda document and AWS
  AgentCore stores. Only a custom `outputElement` of the ad-hoc sub-process that holds the tools can set the key, for
  example with an AI Agent Task. Migration: none needed for a value that is no flag. A process that sets the key to a string such as `"true"` or to an integer now gets a flagged
  result, also in an instance that started on 8.10, so rename the key to avoid it. A custom `ConversationStore` that
  stored such a value with 8.10 now reads it as a flag. To avoid it, drop the `toolCallError` key of the tool call
  results that the store holds from 8.10. See
  [ADR 026](adr/026-drop-tool-call-error-values-that-are-no-flag.md).
- The conversation of an agent instance with the `documents` feature stores each document as a document marker, a plain
  JSON object `{"type":"camunda.agenticai.documentMarker","id":"doc_…"}` (with `"delivery":"content"` for a document
  whose content goes to the model) inside the object content of a message, at the place of the document, and an
  incoming object whose `type` is `camunda.agenticai.documentMarker` or `camunda.agenticai.literal` wrapped in
  `{"type":"camunda.agenticai.literal","value":…}` (`AgentDocumentMarker`, `ReservedTypeLiteral`). A custom
  `ConversationStore` keeps them like any other object content. What a marker stands for is in the agent documents of
  the agent context, not in the store, so code that rewrites the agent context must keep `documents` and
  `responseDocuments`. Instances without the feature store their documents as before.
- The assistant message in the `responseMessage` of an `AgentResponse` (`includeAssistantMessage`) also carries `kind`
  for a runtime tool call and `rejection` for a rejected call.
- Do not rely on the JSON shape of these fields in external systems.

### V1 provider configuration

The switch `camunda.connector.agenticai.aiagent.rewrite-v1-provider-config-to-v2` is removed. v1 provider
configurations always run on the native providers, and the connector logs a warning at startup while the property is
set. The native Gemini provider reads the thought signatures that the LangChain4j Vertex AI path persisted, so Gemini 3
conversations continue.

The LangChain4j vendor factories and their dependencies are removed. A generic bridge for custom providers stays
([ADR 019](adr/019-langchain4j-extension-bridge.md), [how to use it](../connector-aiagent/docs/custom-langchain4j-provider.md)).
It is off by default. Set `camunda.connector.agenticai.aiagent.langchain4j.enabled=true` to load it. If you have a
custom factory:

- `LangChain4JChatModelFactory` is removed. Implement `ChatModelFactory` and return a `LangChain4JChatModel`, which you
  create with the constructor of `LangChain4JChatModel`. `providerType()` is removed from the factory.
- `ToolCallMetadataDecorator` is replaced by a `ToolCallMetadataCodec`, which you pass to the constructor of `LangChain4JChatModel`.
- The token usage mapping `mapTokenUsage` moves to `LangChain4JChatModel#mapTokenUsage`. To map more detail, use the
  constructor of `LangChain4JChatModel` with your own mapper.
- `LangChain4JChatModel` takes the `ChatModelConfiguration` and a `ToolCallMetadataCodec`, and `ChatMessageConverter` takes the provider ID and a `ToolCallMetadataCodec`, instead of the v1 `ProviderConfiguration`.
- The v1 `ProviderConfiguration` records no longer implement `ChatModelConfiguration`.

### OkHttp proxy lookup

`AgenticAiHttpProxySupport.okHttpProxy(String scheme)` is replaced by `okHttpProxy(URI target)`. The new method takes the
endpoint the client connects to. For a non-proxy host it returns `Proxy.NO_PROXY`, a direct connection. Migration: pass
the endpoint URI of your client instead of its scheme, and apply the returned proxy as before.

### OAuth token errors

When the OAuth token endpoint rejects a client-credentials request, the error reports only the HTTP status, for
example `OAuth token endpoint returned HTTP 401`. The error code stays the HTTP status. The error no longer contains
the token endpoint's response body or headers, in the message or in the error variables. This applies to MCP clients
and model providers that use OAuth client-credentials authentication. Why: a token endpoint can echo credentials in
its response. Migration: read the reason for the rejection in the identity provider's logs.

## Camunda 8.9 to 8.10

Summary of what changes for a custom extension. Details follow in the linked sections.

| Area                                                                              | Affects                                            |
| --------------------------------------------------------------------------------- | -------------------------------------------------- |
| [Conversation storage SPI](#conversation-storage-spi-redesign)                    | Custom `ConversationStore` implementations         |
| [Chat model SPI](#chat-model-spi)                                                 | Custom model integrations (`AiFrameworkAdapter`, LangChain4j `ChatModelFactory`) |
| [Moved and removed classes](#moved-and-removed-classes)                           | Any code importing the module's model or utility classes |
| [Persisted data and message model](#persisted-data-and-message-model)             | Code reading stored messages, message metadata, or agent context |
| [Job types and element templates](#job-types-and-element-templates)               | Hybrid setups overriding job worker types          |

Application-level changes when upgrading the host project:

- The 8.10 connector runtime is built on Spring Boot 4.x. Set `version.connectors` to `8.10.0`.
- Register custom `ConversationContext` subtypes on the connector runtime's `ObjectMapper` beans
  (`connectorObjectMapper`, `outboundConnectorObjectMapper`). These mappers are built from
  `ConnectorsObjectMapperSupplier.getCopy()` with `defaultCandidate = false`, so Spring Boot's
  `Jackson2ObjectMapperBuilderCustomizer`/`JsonMapperBuilderCustomizer` beans do not reach them. A
  `BeanPostProcessor` calling `registerSubtypes(...)` on every `ObjectMapper` bean works. There is
  currently no dedicated extension point for this.
- To serialize messages (for example into a JSON column), use the runtime's `@ConnectorsObjectMapper`
  `ObjectMapper` instead of a custom one. It registers the Jackson modules for connector types such
  as document references.

### Conversation storage SPI redesign

**ADR**: [003-conversation-storage-spi-redesign](adr/003-conversation-storage-spi-redesign.md)

#### `ConversationStore`

- `executeInSession(AgentExecutionContext, AgentContext, ConversationSessionHandler<T>)` removed.
  Use `createSession(AgentExecutionContext, AgentContext)` instead — returns a `ConversationSession`
  that should be used via try-with-resources.
- `compensateFailedJobCompletion(AgentExecutionContext, AgentContext, Throwable)` removed (was
  deprecated and never invoked). Replaced by
  `onJobCompleted(AgentExecutionContext, AgentContext)` and
  `onJobCompletionFailed(AgentExecutionContext, AgentContext, JobCompletionFailure)` — both default
  no-ops. The execution context is provided so implementations can create temporary sessions for
  compensation if needed.

#### `ConversationSession`

- Now extends `AutoCloseable`. The default `close()` is a no-op; implementations managing
  external resources (e.g., AWS clients) should override it.
- `loadIntoRuntimeMemory(AgentContext, RuntimeMemory)` removed.
  Use `loadMessages(AgentContext)` instead — returns a `ConversationLoadResult`.
- `storeFromRuntimeMemory(AgentContext, RuntimeMemory)` removed.
  Use `storeMessages(AgentContext, ConversationStoreRequest)` instead — returns a
  `ConversationContext` (storage cursor). The caller assembles the full `AgentContext` via
  `agentContext.withConversation(returnedContext)`.

#### `ConversationSessionHandler`

- Deleted. No longer needed with the factory pattern.

#### New types

- `ConversationLoadResult` — wraps `List<Message>` returned by `loadMessages`.
- `ConversationStoreRequest` — wraps `List<Message>` passed to `storeMessages`.

#### Migration guide for custom implementations

1. Replace `executeInSession(ctx, agentCtx, handler)` with `createSession(ctx, agentCtx)` returning
   a `ConversationSession`.
2. In your session, replace `loadIntoRuntimeMemory` with `loadMessages` returning a
   `ConversationLoadResult`.
3. Replace `storeFromRuntimeMemory` with `storeMessages` accepting a `ConversationStoreRequest` and
   returning only the `ConversationContext`. Do not assemble the full `AgentContext` — the caller
   does that.
4. If your session manages external resources (connections, clients), override `close()`.
5. Remove any `ConversationSessionHandler` references.

### Chat model SPI

**ADRs**: [009-chat-model-provider-spi](adr/009-chat-model-provider-spi.md),
[014-route-v1-requests-through-native-providers](adr/014-route-v1-requests-through-native-providers.md)

The LangChain4j bound `AiFrameworkAdapter` is replaced by a module-owned SPI in
`io.camunda.connector.agenticai.aiagent.chatmodel` (`ChatModelFactory` and `ChatModel`). Native
providers (Anthropic, OpenAI including Microsoft Foundry, Google Gemini including Vertex AI, AWS
Bedrock Converse, Mistral) implement it and are the target for the new `v2` element templates.

The previous LangChain4j factories (`AiFrameworkAdapter`, `ChatModelFactory`, `ChatModelFactoryImpl`
and the rest of the `aiagent.framework.langchain4j` package) are removed. If you overrode or
extended them, adapt the logic to the new factories. Alternatively, register a `ChatModelFactory` bean for the **Custom Implementation** provider of the `v2` templates.
It can build on the LangChain4j bridge to reuse an existing LangChain4j chat model. The
connector creates and closes one `ChatModel` per request, so register only the factory as a bean.
`ChatModelRegistry` fails when zero or more than one factory matches, so `supports` must only match
the configurations your factory owns.

By default, v1 provider configurations (legacy element templates) are rewritten to their v2
equivalent and run on the native providers
(`camunda.connector.agenticai.aiagent.rewrite-v1-provider-config-to-v2`, default `true`). The
switch is temporary and will be removed in a future release. The LangChain4j based factories
(`aiagent.chatmodel.provider.langchain4j`) are only used when the switch is `false` and are
deprecated.

### Moved and removed classes

All message, tool and context model classes moved from the shared `model` package into the `aiagent`
package. Update the imports (the artifact `connector-agentic-ai` is unchanged).

| 8.9 (`io.camunda.connector.agenticai`)  | 8.10 (`io.camunda.connector.agenticai`)    |
| --------------------------------------- | ------------------------------------------ |
| `model.message.*`                       | `aiagent.model.message.*`                  |
| `model.message.content.*`               | `aiagent.model.message.content.*`          |
| `model.tool.*`                          | `aiagent.model.tool.*`                     |
| `model.AgenticAiRecord`                 | `common.AgenticAiRecord`                   |
| `JsonSchemaConstants`                   | `common.JsonSchemaConstants`               |
| `util.BpmnUtils`, `util.CollectionUtils`, `util.ObjectMapperConstants` | `common.util.*`  |
| `util.ConnectorUtils`, `util.JacksonExceptionMessageExtractor`, `util.ResponseTextUtil` | `aiagent.util.*` |
| `aiagent.model.request.provider.*`      | `aiagent.model.request.v1.*`               |

Replaceable beans that no longer exist. Their logic moved into the request handlers
(`BaseAgentRequestHandler` and its task and sub-process subclasses) and there is no replacement
extension point. A custom bean of these types is no longer used:

- `AgentLimitsValidator` and `AgentLimitsValidatorImpl`
- `AgentMessagesHandler` and `AgentMessagesHandlerImpl`
- `JobWorkerAgentRequestHandler` and `OutboundConnectorAgentRequestHandler`, replaced by
  `AgentTaskRequestHandler` and `AgentSubProcessRequestHandler`

Removed with the job worker consolidation into the SDK
([ADR 002](adr/002-consolidate-job-worker-into-sdk.md)): the `aiagent.jobworker` package
(`AiAgentJobWorkerHandler(Impl)`, `AiAgentJobWorkerValueCustomizer`,
`JobWorkerAgentExecutionContextFactory(Impl)`, `JobWorkerAgentResult`) and the
`JobWorkerAgent*`/`OutboundConnectorAgent*` execution context and request classes in
`aiagent.model` and `aiagent.model.request`. The two AI Agent flavors are regular outbound connector
functions that return SDK `ConnectorResponse` types.

### Persisted data and message model

- `AgentContext` carries a `schemaVersion`. State written by 8.9 has no version and is upgraded on
  read. The write path always persists the current shape, so a conversation migrates on its next
  write. Do not rely on the JSON shape of `agentContext` or of stored messages in external systems.
- Rolling back to 8.9 after 8.10 wrote conversation state is not supported. An 8.9 runtime fails on
  state that carries a newer schema version, so existing agent jobs can fail. Plan the upgrade
  accordingly before the first 8.10 write.
- Every message has a stable, connector generated `id`
  ([ADR 012](adr/012-stable-self-generated-message-ids.md)). Assistant messages can carry a
  `StopReason`.
- Tool call results carry structured content (a list of content blocks) and an optional
  `completedAt` timestamp ([ADR 008](adr/008-tool-result-history-timestamps.md)). For the AI Agent
  Task, the tools sub-process must set `completedAt: now()` in the output element, otherwise the
  connector uses the time it processes the results.
- The content model gains `ReasoningContent` (opaque provider reasoning payload) and
  `ProviderContent` (a provider native block, preserved verbatim). Code that switches over `Content`
  must handle or ignore them.
- `AgentMetrics.TokenUsage` gains `cacheReadTokenCount`, `cacheCreationTokenCount` and
  `reasoningTokenCount` (omitted from JSON when zero). There is no combined total.
- Only the LangChain4j converter writes the `metadata.framework` entry (`tokenUsage`,
  `finishReason`, and others) that 8.9 stamped on every assistant message. Since v1 requests run on
  native providers by default in 8.10, assistant messages carry provider specific metadata instead (for example OpenAI's `responseId` and `stopReason`). Token
  usage is reported in the agent metrics, not per message.
- Documents inside messages (user prompts, tool results) are serialized as document references. Code
  that persists messages must use an `ObjectMapper` with the connector document modules, such as the
  runtime's `@ConnectorsObjectMapper` mapper.

### Job types and element templates

- The new `v2` element templates run on new job types: `io.camunda.agenticai:aiagent:task:2` and
  `io.camunda.agenticai:aiagent:subprocess:2`. The legacy types stay registered for deployed `v1`
  templates.
- The environment variables `CONNECTOR_AI_AGENT_TASK_TYPE` (AI Agent Task) and
  `CONNECTOR_AI_AGENT_SUBPROCESS_TYPE` (AI Agent Sub-process) override the job type that the
  runtime registers its job worker for. This lets a custom runtime handle agent elements next to
  the default runtime: give it a distinct type and set the same type on the element, using the
  hybrid element template (see [hybrid mode](https://docs.camunda.io/docs/components/connectors/use-connectors-in-hybrid-mode/)). The legacy variables (`CONNECTOR_AI_AGENT_TYPE`,
  `CONNECTOR_AI_AGENT_JOB_WORKER_TYPE`) only affect the legacy job workers.
- Use only the `v2` hybrid element templates for new custom runtimes:
  [AI Agent Task](../connector-aiagent/element-templates/hybrid/agenticai-ai-agent-task.v2-hybrid.json) and
  [AI Agent Sub-process](../connector-aiagent/element-templates/hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json).
