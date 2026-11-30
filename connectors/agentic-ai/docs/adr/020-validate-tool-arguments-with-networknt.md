# Validate tool call arguments with the networknt JSON Schema validator

* Deciders: Agentic AI Team
* Date: Nov 30, 2026

## Status

**Accepted**.

## Context and Problem Statement

A model sends the arguments of a tool call as JSON, and the agent runs the tool with them. The agent does not check them
against the input schema of the tool. A wrong shape, such as a string for an array parameter, reaches the tool element
or the gateway server, and the model learns of it late or never. The agent will check each call against the input
schema and send a rejection to the model, so that the model can correct the call.

The input schema is a full JSON Schema. It comes from the `fromAi` expressions of a process tool, from the MCP and A2A
gateway handlers, and from runtime tools. The check needs a JSON Schema validator in `agentic-ai-common`, because the
AI Agent, the MCP integration and the A2A integration all reach it.

The validator reads untrusted input: arguments from a model and schemas from FEEL expressions and MCP servers. It runs on
every tool call, so its defaults matter as much as its choice.

## Decision Drivers

* **Full JSON Schema**: one rule for every tool kind. A schema that uses `$ref`, `anyOf`, `enum` or `pattern` must be
  enforced as written.
* **No outbound access**: a schema must not make the connector read a URL or a file. A `$ref` to a resource outside the
  document is an SSRF risk.
* **One validator version in the bundle**: the MCP Java SDK already brings a JSON Schema validator. A second library or a
  second version of the same library adds size and a way for two checks to disagree.
* **Predictable messages**: the text that reaches the model names the path and the rule, in English, and never an
  argument value.
* **A small surface**: no library type in a signature of the extension API.

## Considered Options

1. A hand-written check of the common subset of JSON Schema.
2. A different JSON Schema validator library.
3. The networknt `json-schema-validator`, version 3.x, the library that the MCP Java SDK uses.

## Decision Outcome

Chosen option: **Option 3, networknt 3.x**, because it enforces the full specification, and the bundle already contains
it through the MCP Java SDK. Option 1 enforces less than the schemas say and needs its own maintenance for each keyword.
Option 2 adds a second validator to a bundle that has one.

### D1: One configured validator in `agentic-ai-common`

One class in `agentic-ai-common` owns the library, its configuration and the format of the problems. No other package
uses a networknt type. An architecture test enforces this, so MCP and A2A reach the validator through the common class
and cannot configure their own. The extension API exposes a validator type of its own, and no networknt or Jackson type
appears in a signature.

### D2: The configuration closes the defaults that do not fit

The defaults of the library do not suit untrusted schemas, so the validator sets them:

* **No resource loading.** Every IRI is blocked. A `$ref` to another document, a `file:` or `classpath:` resource or an
  unknown `$schema` does not compile. A `$ref` inside the document and a known draft in `$schema` keep working.
* **A schema that cannot work fails when it is compiled.** The library defers some `$ref` errors to the first check, and
  a `pattern` fails in the constructor of its keyword. The compile step builds every nested validator and turns each
  failure into one exception type, so a broken schema fails before the model call and not after it.
* **A number with a zero fraction is an integer.** `5.0` passes `type: integer`, whatever the dialect of the schema.
* **`format` is not checked**, whatever the dialect. A draft before 2019-09 asserts it by default, and a model cannot
  always satisfy it.
* **Messages are in English**, whatever the default locale of the JVM.
* The default dialect is JSON Schema 2020-12. The check is not loose about types, so `"a, b"` is not an array.

### D3: The dependency and its coupling to the MCP SDK

The version of the library is managed in the `agentic-ai` parent pom, at the version that the MCP Java SDK resolves
today. The library is licensed under Apache 2.0. It brings Jackson 3 (`tools.jackson`) and a date-time parser
(`com.ethlo.time:itu`) into `agentic-ai-common`, so into `aiagent-api` and every module that depends on it. The version of
Jackson 3 comes from the BOM of the repository parent. A change of the MCP Java SDK that changes the library version
changes the managed version in the same pull request.

## Consequences

* The extension API now carries Jackson 3 and the date-time parser for extension developers, although it exposes none of
  their types.
* `pattern` runs on the JDK regular expression engine without a time bound. A catastrophic pattern in a schema from an
  MCP server or a FEEL expression can stall a job thread when the model sends matching arguments. This is accepted
  for now.
* A schema that was accepted by a provider but does not compile here, for example one with an `$ref` to another
  document, fails the check.

## Follow-up

* **A bound for `pattern`.** A regular expression engine with a time bound, or a timeout around the check. It closes the
  stall above and needs its own decision, because the options are a new dependency or a change of the check.
