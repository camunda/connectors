# agentic-ai-common

## Purpose

Shared helpers for the agentic AI modules, grouped by topic: JSON, JSON schema, retry, HTTP, validation
and gateway tool constants. The module also holds the common configuration properties. It depends on no
other agentic AI module.

## Key types

- `AgenticAiCommonAutoConfiguration`: registers `AgenticAiHttpProxySupport`, `AgenticAiHttpProperties` and
  `AgenticAiToolSchemaProperties`.
- `AgenticAiHttpProxySupport`: HTTP proxy support for the HTTP clients of the agentic AI connectors.
- `AgenticAiToolSchemaProperties`: the properties under `camunda.connector.agenticai.tools.schema`, with the limits of
  the depth and the size of a tool input schema.
- `AgenticAiRecord`: marks a record that gets a generated builder.
- `CamundaApiRetry`: runs an operation and retries retryable failures with exponential backoff
  (`ExponentialBackoffRetry`).
- `Experimental`: marks an API that may change in an incompatible way in a minor release.
- `GatewayToolConstants`: the name of the BPMN extension property that marks a gateway tool element.
- `JsonSchemaLimits`: the limits for the nesting depth and the size of a JSON schema document, and the check of a
  schema against them.
- `HttpUrl`: validation annotation for an absolute HTTP or HTTPS URL.

## Docs

- [Spring auto-configuration](../docs/architecture/spring-auto-configuration.md)
- [Extension points](../docs/architecture/extension-points.md): gateway tool detection
