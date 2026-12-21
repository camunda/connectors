# Error Codes

## AgentErrorCodes

The codes are defined in
[`AgentErrorCodes`](../../connector-aiagent/src/main/java/io/camunda/connector/agenticai/aiagent/agent/AgentErrorCodes.java)
and thrown as `ConnectorException(errorCode, message)`. `DOCUMENT_ID_COLLISION` and `UNSUPPORTED_DOCUMENT_REFERENCE` are
the codes of `AgentDocumentIdCollisionException` and `UnsupportedDocumentReferenceException` of `aiagent-model`
(`ERROR_CODE`), and `GATEWAY_TOOL_OWNER_NOT_FOUND` is the code of `GatewayToolOwnerNotFoundException` of
`connector-aiagent`; these are `ConnectorException`s themselves. Only the error code is stable: the `error.type` of an
incident is the class of the exception, so it names these classes for their codes. To find a code's current throw site, search the
codebase for its constant. `Value` is the externally visible error code (what BPMN error handling keys
on).

| Constant                                                | Value                                          | When                                                                   |
|---------------------------------------------------------|------------------------------------------------|------------------------------------------------------------------------|
| `ERROR_CODE_NO_USER_MESSAGE_CONTENT`                    | `NO_USER_MESSAGE_CONTENT`                      | user messages list is empty (task connector)                            |
| `ERROR_CODE_TOOL_CALL_RESULTS_ON_EMPTY_CONTEXT`         | `TOOL_CALL_RESULTS_ON_EMPTY_CONTEXT`           | tool results arrive but there is no prior conversation                  |
| `ERROR_CODE_MAXIMUM_NUMBER_OF_MODEL_CALLS_REACHED`      | `MAXIMUM_NUMBER_OF_MODEL_CALLS_REACHED`        | model calls reached the configured maximum                              |
| `ERROR_CODE_FAILED_TO_PARSE_RESPONSE_CONTENT`           | `FAILED_TO_PARSE_RESPONSE_CONTENT`             | JSON parse failure (explicit JSON response format only)                 |
| `ERROR_CODE_FAILED_MODEL_CALL`                          | `FAILED_MODEL_CALL`                            | the chat model call threw                                               |
| `ERROR_CODE_UNSUPPORTED_MODEL_CONFIGURATION`            | `UNSUPPORTED_MODEL_CONFIGURATION`              | model configuration is invalid for the provider                         |
| `ERROR_CODE_MODEL_RESPONSE_CONTENT_FILTERED`            | `MODEL_RESPONSE_CONTENT_FILTERED`              | provider blocked the model response with content filtering              |
| `ERROR_CODE_MODEL_CONTEXT_WINDOW_EXCEEDED`              | `MODEL_CONTEXT_WINDOW_EXCEEDED`                | model's context window was exceeded before it finished responding       |
| `ERROR_CODE_MODEL_RESPONSE_GUARDRAIL_INTERVENED`        | `MODEL_RESPONSE_GUARDRAIL_INTERVENED`          | provider blocked the model response with a guardrail policy             |
| `ERROR_CODE_MIGRATION_MISSING_TOOLS`                    | `MIGRATION_MISSING_TOOLS`                      | existing tools were removed after a process migration                   |
| `ERROR_CODE_MIGRATION_GATEWAY_TOOL_DEFINITIONS_CHANGED` | `MIGRATION_GATEWAY_TOOL_DEFINITIONS_CHANGED`   | gateway tools were added or removed after a process migration           |
| `ERROR_CODE_DOCUMENT_ID_COLLISION`                      | `DOCUMENT_ID_COLLISION`                        | a document gets the id of a different document the agent already knows or one registered with it (the ids are derived from the store id and the document id, so this needs a hash collision of the 48 bit id) |
| `ERROR_CODE_UNSUPPORTED_DOCUMENT_REFERENCE`             | `UNSUPPORTED_DOCUMENT_REFERENCE`               | an agent instance with the `documents` feature gets a document that is not a Camunda document, an external or an inline document, in the user prompt, a tool call result or an event; the message names the kind of the document and the place. The incident repeats on retry until the process passes a Camunda document |
| `ERROR_CODE_DOCUMENT_PARAMETER_SCHEMA_INVALID`          | `DOCUMENT_PARAMETER_SCHEMA_INVALID`            | a tool of the process of an agent instance with the `documents` feature has the type `document` where no document parameter can sit, such as in an `anyOf` alternative or in a type array; the message names the tool |
| `ERROR_CODE_DOCUMENT_PARAMETER_NOT_SUPPORTED`          | `DOCUMENT_PARAMETER_NOT_SUPPORTED`             | an agent instance without the `documents` feature is offered a tool with a document parameter, a tool of the process with the type `document` or an enabled runtime tool (turn document references on for new agent instances); the message names the tool, and the parameter for an input schema with named parameters |
| `ERROR_CODE_TOOL_INPUT_SCHEMA_INVALID`                  | `TOOL_INPUT_SCHEMA_INVALID`                    | the input schema of a tool of the agent, from the process, a gateway or the runtime, is nested deeper than 64 levels or is larger than 262144 bytes (256 KiB) as JSON, checked when the agent loads the tools of the process and at the start of each job; the message names the tool. This limit is not configurable. A schema that a gateway discovery returned stays over the limit on retry, so fix it at its source (the MCP server or the A2A agent), then cancel the instance and start a new one. For an agent that runs with stored definitions, correct `agentContext.toolDefinitions` in Operate, or cancel it and start a new instance. This error also occurs when the model calls a tool whose schema does not compile, such as an invalid `pattern`, a `$ref` to a resource outside the schema, an unknown `$schema`, or when the check of the arguments does not finish, such as for a `$ref` that refers to its own schema without descending into the arguments. The job fails before any call of the message runs, so a valid call of the same message does not run either, and a retry calls the model again. Fix the schema, or turn the argument check off with `camunda.connector.agenticai.aiagent.tool-argument-validation.enabled=false`. A running instance keeps its tool definitions, so a fixed process tool schema reaches it through process instance migration; for a gateway tool schema that does not compile, use the switch |
| `ERROR_CODE_RESPONSE_SCHEMA_INVALID`                    | `RESPONSE_SCHEMA_INVALID`                      | the response JSON schema is nested deeper than 64 levels or is larger than 262144 bytes (256 KiB) as JSON, checked when the agent configuration is built at the start of each job. Not configurable: fix the input of the connector. An AI Agent Sub-process keeps the input it started with, so correct the input variable in Operate, or cancel it and start a new instance |
| `ERROR_CODE_AGENT_INSTANCE_CREATION_FAILED`             | `AGENT_INSTANCE_CREATION_FAILED`               | agent instance creation failed (retries exhausted or non-retryable)     |
| `ERROR_CODE_AGENT_INSTANCE_UPDATE_FAILED`               | `AGENT_INSTANCE_UPDATE_FAILED`                 | agent instance update failed (retries exhausted or non-retryable)       |
| `ERROR_CODE_TOOL_NAME_CONFLICT`                         | `TOOL_NAME_CONFLICT`                           | two tools offered by the agent have the same name, whether they come from the process, a gateway or the runtime, checked on every job and when a process instance migration merges the tools |
| `ERROR_CODE_GATEWAY_TOOL_OWNER_NOT_FOUND`               | `GATEWAY_TOOL_OWNER_NOT_FOUND`                 | a tool that the agent stored before 8.11 has no gateway metadata, is not a tool of the process, and no gateway tool handler, or more than one, claims its name with `GatewayToolHandler.elementIdOfLegacyToolName`; checked on every job when the agent loads its stored context, before the tools are read. The message names the tool. On a job that runs on another process definition than the stored one (a process instance migration), a name that no handler claims does not end here: the migration check reports it with `ERROR_CODE_MIGRATION_MISSING_TOOLS`. Two claims end here on every job |
| `ERROR_CODE_AGENT_INSTANCE_SUPERSEDED`                  | `AGENT_INSTANCE_SUPERSEDED`                    | a batched agent instance update was rejected because the job activation was superseded (zero retries) |

Additional errors from `CamundaClientProcessDefinitionAdHocToolElementsResolver`:
- `AD_HOC_SUB_PROCESS_NOT_FOUND` — element ID doesn't resolve to an `AdHocSubProcess` in BPMN
- `AD_HOC_TOOL_DEFINITION_INVALID` — FEEL expression on a mapping fails to parse

All errors are thrown as `ConnectorException(errorCode, message)`.

For MCP error codes, see [`mcp-client.md`](../../connector-mcp/docs/mcp-client.md#error-codes).
For A2A error codes, see [`a2a-client.md`](../../connector-a2a/docs/a2a-client.md#error-codes).
