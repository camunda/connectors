# agentic-ai-test-support

## Purpose

Test helpers shared by the tests of the agentic AI modules. The modules use it in test scope. Not shipped.

## Key types

`TestNulls` in package `io.camunda.connector.agenticai.testsupport` lets a test pass `null` on purpose.
NullAway treats the result of `TestNulls.castToNonNull` as non-null.

`FakeProxyServer` in the same package is a minimal HTTP forward proxy for
tests that check that a client routes through the configured proxy. It records the request lines and the
`Proxy-Authorization` header, and can demand proxy authentication.

## Docs

- [ErrorProne](../AGENTS.md#errorprone): how tests pass `null` on purpose
- [Modules](../AGENTS.md#modules): where the module sits in the module structure
