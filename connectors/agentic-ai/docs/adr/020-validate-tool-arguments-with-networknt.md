# Validate tool call arguments with the networknt JSON Schema validator

* Deciders: Agentic AI Team
* Date: Dec 2, 2026

## Status

**Accepted**. Extended by [ADR 028](028-argument-syntax-check-by-the-chat-model.md).

## Context and Problem Statement

A model sends the arguments of a tool call as JSON, and the agent runs the tool with them. Without a check against the
input schema of the tool, a wrong shape, such as a string for an array parameter, reaches the tool element, the gateway
server or the runtime tool, and the model learns of it late or never. The agent checks each call against the input
schema when it admits the call, and a call that does not match gets a rejection that the model reads.

The input schema is a full JSON Schema. It comes from the `fromAi` expressions of a process tool, from an MCP server or
an A2A agent through a gateway tool, and from a runtime tool. The validator reads untrusted input: arguments from a model
and schemas from FEEL expressions and MCP servers. It runs on every tool call, so its defaults matter as much as its
choice.

## Decision Drivers

* **Full JSON Schema**: one rule for every tool kind. A schema that uses `$ref`, `anyOf`, `enum` or `pattern` must be
  enforced as written.
* **No outbound access**: a schema must not make the connector read a URL or a file. A `$ref` to a resource outside the
  document is an SSRF risk.
* **One validator version in the bundle**: the MCP Java SDK already brings a JSON Schema validator. A second library or a
  second version of the same library adds size and a way for two checks to disagree.
* **Predictable messages**: the text that reaches the model names the path and the rule, in English, and never an
  argument value.

## Considered Options

1. A hand-written check of the common subset of JSON Schema.
2. A different JSON Schema validator library.
3. The networknt `json-schema-validator`, version 3.x, the library that the MCP Java SDK uses.

## Decision Outcome

Chosen option: **Option 3, networknt 3.x**, because it enforces the full specification, and the bundle already contains
it through the MCP Java SDK. Option 1 enforces less than the schemas say and needs its own maintenance for each keyword.
Option 2 adds a second validator to a bundle that has one.

### D1: One configured validator in `connector-aiagent`

One package-private class next to the tool call admission owns the library, its configuration and the format of the
problems. The admission checks the calls of every tool kind with it, so a gateway tool handler cannot skip or replace
the check, and no networknt type appears in the extension API.

The validator shares one static schema registry across all job threads. The registry does not cache inline schemas, so
the memory use stays flat and the cost of a compile is paid on every call of `compile`.

### D2: The configuration closes the defaults that do not fit

The defaults of the library do not suit untrusted schemas, so the validator sets them:

* **No resource loading.** Every IRI is blocked. A `$ref` to another document, a `file:` or `classpath:` resource or an
  unknown `$schema` does not compile. A `$ref` inside the document and a known draft in `$schema` keep working.
* **A schema that cannot work fails when it is compiled.** The library defers some `$ref` errors to the first check, and
  a `pattern` fails in the constructor of its keyword. The compile step builds every nested validator and turns each
  failure into one exception type.
* **A number with a zero fraction is an integer.** `5.0` passes `type: integer`, whatever the dialect of the schema.
  Some providers deliver integer arguments as floating point or decimal numbers.
* **`format` is not checked**, whatever the dialect. A draft before 2019-09 asserts it by default, and a model cannot
  always satisfy it.
* **Messages are in English**, whatever the default locale of the JVM.
* The default dialect is JSON Schema 2020-12. The check is not loose about types, so `"a, b"` is not an array.

### D3: The dependency and its coupling to the MCP SDK

The version of the library is managed in the `agentic-ai` parent pom, at the version that the MCP Java SDK resolves. The
library is licensed under Apache 2.0. It brings Jackson 3 (`tools.jackson`) into `connector-aiagent`. The version of
Jackson 3 comes from the BOM of the repository parent. A change of the MCP Java SDK that changes the library version
changes the managed version in the same pull request.

## Consequences

* The schema of a tool compiles only when the model calls the tool. A schema that does not compile fails the job after
  the model call, with the error code `TOOL_INPUT_SCHEMA_INVALID`.
* A schema that a provider accepts but that does not compile here, for example one with a `$ref` to another document,
  fails the job when the model calls the tool.
* The check leaves out the schema of each document parameter, because the document resolution checks these values. A
  `$ref` to the schema of a document parameter accepts any value but `null`.
* `pattern` is an ECMA 262 expression in JSON Schema but runs on the JDK regular expression engine, so a pattern with
  syntax that only ECMA 262 knows does not compile.
* A call that fails the check is checked again without the `null` object entries that the first check reported, but
  this omission does not look into the alternatives of `anyOf`, `oneOf` or `allOf`. So a `null` that only a failing
  alternative rejects, by a rule other than a `false` schema, is left out too, and a required parameter that another alternative allows as `null` is then
  missing. A `null` for a property that the schema forbids stays: the
  check reports the property by name on its object (`additionalProperties`, `propertyNames`), or the schema of the
  property is `false` in any rule, also in an alternative or next to a rule that rejects the `null` by its type.
  `unevaluatedProperties` does not count, because it also reports the declared properties whose own
  check fails, and neither do prohibitions that the check does not report by name, such as `not`. A `null` for such a
  property is omitted.
* `pattern` runs on the JDK regular expression engine without a time bound. A catastrophic pattern in a schema from an
  MCP server or a FEEL expression can stall a job thread when the model sends matching arguments.

## Follow-up

* **A bound for `pattern`.** A regular expression engine with a time bound, or a timeout around the check. It closes the
  stall above and needs its own decision, because the options are a new dependency or a change of the check.
