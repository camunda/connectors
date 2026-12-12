# aiagent-model

## Purpose

The agent model that the extension points use: the agent state and context, messages and their
content, tools, tool calls and tool call results, and the request configuration records. The module
does not depend on Spring.

## Key types

- `AgentContext`: the persisted agent state. The AI Agent stores it in the `agentContext` process
  variable.
- `AgentExecutionContext`: the request context of one job activation. It is not persisted.
- `AgentConfiguration`: the configuration of one handler invocation (chat model, prompts, memory,
  limits, events, response and tools). `AgentConfiguration.fromContextData` builds it from the data of a job and
  checks the response JSON schema against the schema limits.
- `Message` with `SystemMessage`, `UserMessage`, `AssistantMessage` and `ToolCallResultMessage`, and
  `Content` with `TextContent`, `DocumentContent`, `ObjectContent`, `ReasoningContent` and `ProviderContent`.
  A tracked conversation stores a document as an `AgentDocumentMarker` inside an `ObjectContent`, and wraps incoming
  data with a reserved `type` in a `ReservedTypeLiteral`. The agent turns a marker into a handle before the model call.
- `ToolDefinition`, `GatewayToolDefinition`, `ToolCall`, `ToolCallResult` and `ToolCallResultContent`.
  `ToolKind` tells whether a tool is a BPMN element of the process or a runtime tool. `DocumentParameter` is a
  parameter of a tool input schema that carries a document (`ToolDefinition.documentParameters()`); it resolves the
  handles in the arguments of a call. `AgentDocumentHandle` owns the JSON of a handle: its schema and the reading of a value
  the model passes.
- `ConversationContext`: the pointer to the stored conversation. `ConversationContextSubtypes` registers
  custom subtypes.
- `ChatModelConfiguration`: the provider and model that a chat model factory selects on.
- `DocumentContentCapabilities`, `DocumentContentKind` and `DocumentContentDecision`: the content types and per-kind
  byte size limits a chat model reads, and the pure metadata-based admission decision run before expanding document
  content for the model.

## Docs

- [Data model and agent context](docs/data-model.md)
- [Agent state machine](../connector-aiagent/docs/agent-state-machine.md): the transitions of the agent state
- [Agentic loop](../docs/architecture/agentic-loop.md)
- [Extension points](../docs/architecture/extension-points.md)
