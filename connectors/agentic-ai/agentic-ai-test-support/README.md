# agentic-ai-test-support

## Purpose

Test helpers shared by the tests of the agentic AI modules. The modules use it in test scope. Not shipped.

## Key types

`TestNulls` in package `io.camunda.connector.agenticai.testsupport` lets a test pass `null` on purpose.
NullAway treats the result of `TestNulls.castToNonNull` as non-null.

## Docs

- [ErrorProne](../AGENTS.md#errorprone): how tests pass `null` on purpose
