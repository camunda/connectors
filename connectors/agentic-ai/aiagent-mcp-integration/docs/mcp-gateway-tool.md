# MCP Integration

MCP (Model Context Protocol) enables the AI Agent to discover and call tools from MCP servers. Two connector types:

- **MCP Client** (`McpClientFunction`, type `io.camunda.agenticai:mcpclient:1`): Pre-configured MCP connections on the runtime
- **MCP Remote Client** (`McpRemoteClientFunction`, type `io.camunda.agenticai:mcpremoteclient:1`): On-demand remote connections

Tool naming: `MCP_<elementName>___<mcpToolName>` — one MCP server = many tools, triple-underscore separates gateway element from tool name.

For the complete MCP reference including data model, client lifecycle, transport/auth configuration, filtering, Spring configuration, and error codes, see **[`mcp-client.md`](../../connector-mcp/docs/mcp-client.md)**.

## End-to-End Sequence (Agent Integration)

```mermaid
sequenceDiagram
  autonumber
  actor User as User
  participant AAC as AI Agent Connector
  participant LLM as LLM
  participant MCPC as MCP Client Connector
  participant MCPS as MCP Server

  User ->>+ AAC: new request

  %% MCP tool lookup
  AAC ->>+ MCPC: list tools
  deactivate AAC
  MCPC ->>+ MCPS: list tools
  note left of MCPC: no LLM interaction<br>(process flow only)
  MCPS -->>- MCPC: MCP tools
  MCPC -->>- AAC: MCP tools

  %% LLM call with tool definitions
  activate AAC
  AAC ->>+ LLM: request including MCP tools
  LLM -->>- AAC: tool call requests

  %% MCP tool call
  AAC ->>+ MCPC: call tool A
  deactivate AAC
  MCPC ->>+ MCPS: call tool A
  MCPS -->>- MCPC: tool A response
  MCPC -->>- AAC: tool A response
  activate AAC

  %% LLM feedback based on tool call
  AAC ->>+ LLM: tool call response
  LLM -->>- AAC: AI response derived from tool call

  AAC -->>- User: final response
```

## Tool Name Convention

`McpToolCallIdentifier` manages the naming scheme:

```
MCP_<elementName>___<mcpToolName>
```

- Prefix: `MCP_`
- Element name: BPMN element ID of the MCP Client in the AHSP — must NOT contain `___`
- Separator: `___` (triple underscore)
- MCP tool name: the tool's name on the MCP server — CAN contain `___`

Example: `MCP_MyFilesystem___readFile`

Pattern: `^MCP_(?<elementName>\S+?)___(?<mcpToolName>\S+)$` — note `\S+?` (non-greedy) on element name so any `___`
in the tool name is captured correctly.

Discovery tool call IDs use a different format: `MCP_toolsList_<elementId>` — NOT a valid `McpToolCallIdentifier`.

## Discovery Flow

```
1. Agent enters INITIALIZING state
2. AdHocToolsSchemaResolver identifies MCP Client element via gateway type extension
3. McpClientGatewayToolHandler.initiateToolDiscovery():
   - Validates element IDs don't contain "___"
   - Returns the MCP client element IDs as its state, which the agent stores in
     agentContext.properties.mcpClient.elementIds
   - Creates tool call: id="MCP_toolsList_<elementId>", name="<elementId>",
     args={method: "tools/list"}
4. Agent completes job with activateElement("<elementId>") and
   variables {toolCall: {method: "tools/list"}, toolCallResult: ""}
5. MCP Client connector picks up the tool call, calls listTools on MCP server
6. Result (McpClientListToolsResult with tool definitions) flows back via outputElement
7. Agent receives result in TOOL_DISCOVERY state
8. McpClientGatewayToolHandler.handleToolDiscoveryResults():
   - Converts each McpToolDefinition → ToolDefinition
   - Name: MCP_<elementId>___<mcpToolName>
   - Schema: inputSchema from MCP server
   - Returns each tool as a DiscoveredGatewayTool with the elementId
9. The registry writes metadata.gateway = {type: "mcpClient", elementId: <elementId>} into each tool and merges
   the tools into agentContext.toolDefinitions
10. State → READY, tools available to LLM
```

## Tool Call Execution Flow

```
1. LLM requests tool call: "MCP_MyFilesystem___readFile" with args {path: "/foo"}
2. McpClientGatewayToolHandler.transformToolCalls():
   - Finds the tool definition with the name of the call in the agent context and reads its
     `metadata.gateway` (type `mcpClient`, elementId="MyFilesystem"). A call whose tool definition has no
     such metadata is not an MCP call and passes through unchanged
   - Parses McpToolCallIdentifier only for the MCP tool name: mcpToolName="readFile"
   - Transforms to: ToolCall(id=<original>, name="MyFilesystem",
     args={method: "tools/call", params: {name: "readFile", arguments: {path: "/foo"}}})
3. Agent completes job with activateElement("MyFilesystem")
4. MCP Client connector executes callTool("readFile", {path: "/foo"})
5. Result flows back as toolCallResult (McpClientCallToolResult)
6. McpClientGatewayToolHandler.transformToolCallResults():
   - Extracts tool name from result, rebuilds fully qualified name
   - Maps content: if single McpTextContent → use string directly, else use the typed
     List<McpContent> as the transformed ToolCallResult content
   - Returns ToolCallResult with name="MCP_MyFilesystem___readFile"
7. Agent presents result to LLM with the original fully qualified tool name
8. The handler extracts no documents. The agent finds every Document in the transformed content
   itself, at any depth, including McpDocumentContent and
   McpEmbeddedResourceContent.BlobDocumentResource entries and Documents inside object content.
   An agent instance without the documents feature sends only the Camunda Documents of the result
   of a handler-managed tool as tag and content pairs (see extension-points.md "Document
   Extraction from Tool Call Results" and ADR 030); an external or inline reference stays
   reference JSON. An instance with the feature registers the documents the model reads as
   handles instead.
```

## McpClientAgenticToolAutoConfiguration

Auto-configuration ordered after `McpClientAutoConfiguration`.

**Condition**: `camunda.connector.agenticai.mcp.client.agentic.tool.enabled` (default: **true**)

Beans: `McpClientGatewayToolDefinitionResolver`, `McpClientGatewayToolHandler`

## Error Codes

From `McpClientGatewayToolHandler`:
- `MCP_GATEWAY_INVALID_TOOL_DEFINITIONS` — Activity IDs contain `___` separator (would break naming)

## Key Source Files

| File                                           | Purpose                                                       |
|------------------------------------------------|---------------------------------------------------------------|
| `McpClientGatewayToolHandler.java`             | Gateway handler: discovery, name transform, result transform  |
| `McpToolCallIdentifier.java`                   | Tool name parsing/construction (`MCP_<element>___<tool>`)     |
| `McpClientGatewayToolDefinitionResolver.java`  | Identifies MCP elements in AHSP                               |
| `McpClientAgenticToolAutoConfiguration.java`   | Spring config for MCP gateway beans                           |
