# Check document content against model provider capabilities before expansion

* Deciders: Agentic AI Team
* Date: Dec 13, 2026

## Status

**Accepted**. Extends [ADR 018](018-document-flow.md), [ADR 022](022-stored-form-of-documents.md), and
[ADR 009](009-chat-model-provider-spi.md), and closes the follow-up "A check of the content against the provider"
([#10417](https://github.com/camunda/connectors/issues/10417)).

## Context and Problem Statement

In an agent instance with the `documents` feature, documents whose stored markers carry the delivery `content` (from
`c8__load_document`, user prompt delivery `content`, or tool results) are expanded into `DocumentContent` blocks before
every model call. Without a pre-expansion check, any document whose content type the active model provider cannot read,
or whose size exceeds the provider's limit, fails the model call. Because the stored marker remains in the conversation
until its message leaves the context window, every retry of the job fails the same way.

An earlier guard with a hardcoded list of content types and a single set of size limits failed to fit the target
architecture:

* What a provider reads was duplicated outside each provider's converter and drifted from the converters.
* Sharing a helper between native providers and the LangChain4j bridge violated provider independence.
* Custom chat model providers could not widen the supported content types (for example audio/video for Gemini or Office
  documents for Bedrock Converse) without replacing the guard bean.
* The admission decision was coupled to document stream I/O.

## Decision Drivers

* **Single source of truth per provider**: each provider declares what it reads once, and both the pre-expansion check
  and the provider's own converter classify from that same declaration.
* **Provider independence**: native providers and the LangChain4j integration share no integration code; both depend
  only on the SPI and domain types in `aiagent-api` and `aiagent-model`.
* **Extensibility**: custom providers work out of the box via a sensible default (text, PDF, images) and can widen
  supported kinds and limits without touching core modules.
* **Functional core, imperative shell**: the admission decision lives as a pure, I/O-free domain type in
  `aiagent-model`; document restoration stays in the shell.
* **Prompt-cache stability and statelessness**: the check decides strictly from reference metadata (content type and
  size) and configuration without downloading the document, and never mutates stored conversation state.
* **Operator control**: operators can configure tighter per-kind size limits on top of provider limits without being
  able to raise limits above what the provider itself accepts.

## Considered Options

1. Keep no content check and let unsupported or oversized documents fail model calls.
2. Reintroduce a centralized guard bean with hardcoded MIME-type lists and one set of limits across all providers.
3. Declare per-provider document content capabilities on the `ChatModel` SPI, make the admission decision a pure domain
   type in `aiagent-model`, and enforce it in `DocumentExpander` at model call time.

## Decision Outcome

Chosen option: **Option 3**. Option 1 leaves conversations permanently broken on retries when an unreadable document is
loaded. Option 2 duplicates provider knowledge, drifts from converters, and blocks custom providers from declaring
additional formats such as Bedrock Converse Office documents.

### SPI capability declaration and single source of truth

`ChatModel#documentContentCapabilities` in `aiagent-api` exposes each model's `DocumentContentCapabilities`: the
supported `DocumentContentKind` entries, their `MediaTypePattern` rules, and the provider's maximum byte size per kind.
A default implementation returns `DocumentContentCapabilities#defaults` covering standard text (5 MiB), PDF (10 MiB),
and images (5 MiB), so existing custom providers keep working and can widen the defaults with a builder.

Each built-in provider defines one `DocumentContentCapabilities` declaration and uses it both for its
`ChatModel#documentContentCapabilities` implementation and to classify documents in its content converter:

* **Anthropic**: images (5 MiB), PDF (32 MiB), text (5 MiB).
* **Bedrock Converse**: images (3.75 MiB), PDF (4.5 MiB), Office documents (`doc`, `docx`, `xls`, `xlsx`, 4.5 MiB), and
  text (4.5 MiB).
* **Gemini**: images (20 MiB), PDF (20 MiB), text (20 MiB).
* **OpenAI (Responses and Completions)**: images (20 MiB), PDF (32 MiB), text (10 MiB).
* **Mistral**: images (10 MiB), PDF (50 MiB), text (10 MiB).
* **LangChain4j bridge**: standard defaults (images 5 MiB, PDF 10 MiB, text 5 MiB).

A shared provider contract test verifies that every built-in converter reads every content type its provider declares
and rejects undeclared types.

### Pure domain decision and operator overrides

`DocumentContentDecision` in `aiagent-model` is a sealed outcome (`Allowed`, `UnsupportedContentType`,
`SizeLimitExceeded`) computed purely from effective capabilities and reference metadata (`contentType` and `size`). When
metadata omits `size`, the size check passes without downloading the document.

Operators can tighten limits per kind under `camunda.connector.agenticai.aiagent.documents.max-size.<kind>` using
Spring `DataSize` values. Effective limits take the minimum of the provider limit and the operator limit, so operator
configuration can tighten limits but never exceed a provider's declared ceiling.

### Expansion behavior and `c8__load_document` result wording

`DocumentExpander` runs the check at model call time for every document marker with delivery `content`, covering
`c8__load_document`, user prompt delivery `content`, and tool results in one place. When a document is rejected,
`DocumentExpander` does not restore or download the document; it leaves the handle in place and emits a fixed,
locale-independent sentence stating either the unsupported content type or the byte size and effective limit, while
logging the diagnostic detail. Stored messages and agent documents do not change, so switching to a provider that reads
the format (for example from Anthropic to Bedrock Converse for a `.docx` file) allows the content on subsequent calls.

Because `c8__load_document` runs before expansion and cannot know whether the active provider will accept the content
(or whether deduplication or expiry rules apply on later turns), its stored tool result uses neutral wording
("Requested the content of the document.") instead of promising that the content follows.

## Consequences

* Unsupported or oversized documents in agents with the `documents` feature no longer cause repeated model call
  incidents; the model keeps the handle and can still pass the document to tools.
* Bedrock Converse agents can now read Office documents through `c8__load_document` and user prompts without needing
  special-case overrides.
* Legacy agent instances without the `documents` feature (`UntrackedDocumentHandling`) keep their previous behavior
  unchanged.
* Changing an operator size limit or switching the configured provider changes future expansions of already-stored
  markers on the next request without mutating stored state.

## Follow-up

* **Per-model capability overrides.** Provider-level defaults can be refined per model family once the capability matrix
  ([#10023](https://github.com/camunda/connectors/issues/10023)) lands.
* **Expiry and deduplication in expansion.** Expiry checks
  ([#10239](https://github.com/camunda/connectors/issues/10239)) and single-delivery deduplication
  ([#10488](https://github.com/camunda/connectors/issues/10488)) plug into the same expansion step in
  `DocumentExpander`.
