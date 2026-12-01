# agentic-ai-test-support

## Purpose

Test helpers shared by the tests of the agentic AI modules. The modules use it in test scope. Not shipped.

## Key types

`FakeProxyServer` in package `io.camunda.connector.agenticai.testsupport` is a minimal HTTP forward proxy for
tests that check that a client routes through the configured proxy. It records the request lines and the
`Proxy-Authorization` header, and can demand proxy authentication.

## Docs

- [Modules](../AGENTS.md#modules): where the module sits in the module structure
