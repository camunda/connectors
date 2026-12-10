# connectors-e2e-test-agentic-ai

## Purpose

Agentic AI end-to-end tests. This README is the E2E runbook.

Run the smallest test that covers your change. Real-provider tests make paid API calls; do not run
them or apply the opt-in label without authorization.

## Key types

- `BaseAgenticAiTest`: shared test support of all e2e modules.
- `BaseAgentSubProcessTest` and `BaseAgentTaskTest`: the base classes of the AI Agent tests.
- `AgentTestFixtures`: the paths of the element templates under test.
- `RealProviderApiSmokeSupport`: the provider and model rows of the real-provider tests.

## Docs

- [`AGENTS.md`](AGENTS.md): the e2e modules, running and writing the tests, real-LLM CPT coverage
- [Testing rules](../../connectors/agentic-ai/docs/acceptance-testing.md)

## Test ownership

- **Deterministic Camunda Process Tests (CPT)**: the regular `*Tests` in the
  [AI Agent](connectors-e2e-test-agentic-ai-aiagent/src/test/java/io/camunda/connector/e2e/agenticai/),
  [MCP](connectors-e2e-test-agentic-ai-mcp/src/test/java/io/camunda/connector/e2e/agenticai/mcp/) and
  [A2A](connectors-e2e-test-agentic-ai-a2a/src/test/java/io/camunda/connector/e2e/agenticai/a2a/) e2e modules
  use test chat models or WireMock instead of paid provider APIs. The MCP tests run against a real MCP
  test server in Docker. Process tests still need Docker, and the MCP tests also need the `docker` CLI
  on `PATH`. The stdio MCP client starts one container for each Spring test context. A JVM shutdown hook removes these
  containers. A killed JVM skips the hook and can leave its containers running. Remove them with
  `docker rm -f $(docker ps -aq --filter label=mcp-test-server-stdio)`.
  [`AGENTS.md`](AGENTS.md) lists all e2e modules.
- **Native real-provider CPT**: the
  [`RealProvider*E2ETestIT` classes](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/)
  run the connector in process against real provider APIs, grouped by capability.
- **Document CPT**:
  [`RealProviderMultimodalE2ETestIT.java`](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/RealProviderMultimodalE2ETestIT.java)
  owns user-message documents.
  [`DocumentToolCallResultsIT.java`](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/DocumentToolCallResultsIT.java)
  owns tool-result documents across legacy v1 and native v2 providers.
- **Structured output**: structured JSON generation stays separate from structured output combined with tool
  orchestration. Gemini 3.8 supports the former, but can repeatedly call an already-completed tool when both tools
  and a response schema are present. Its structured-output row therefore runs the AI Agent Task v2 no-tool fixture,
  while providers with `STRUCTURED_OUTPUT_WITH_TOOLS` run the single- and multi-tool subprocess scenarios.
- **Bundle end-to-end tests**:
  [`AiAgentE2ETestIT.java`](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/AiAgentE2ETestIT.java)
  tests the packaged connectors bundle in a separate container.

## Sources of truth

- Provider/model rows, required environment variables, and capabilities:
  [`RealProviderApiSmokeSupport.java`](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/RealProviderApiSmokeSupport.java).
- Document provider/model rows:
  [`DocumentToolCallResultsIT.java`](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/DocumentToolCallResultsIT.java).
- Capability group names:
  [`RealProviderCapabilityTags.java`](connectors-e2e-test-agentic-ai-real-llm/src/test/java/io/camunda/connector/e2e/agenticai/realllm/RealProviderCapabilityTags.java).
- Continuous integration (CI) execution rows and required capability coverage:
  [`registry.json`](connectors-e2e-test-agentic-ai-real-llm/src/test/resources/ai-agent-cpt/registry.json).
- Curated change-selection rules:
  [`impact-map.json`](../../.github/ai-agent-cpt/impact-map.json).

When changing dependency or build inputs relevant to CPT, check the impact map. Update its paths and
add positive and negative cases to
[`test_classify_impact.py`](../../.github/ai-agent-cpt/test_classify_impact.py).
The map is not a complete dependency graph. Change the registry for CI coverage changes and the
workflow for new credential wiring.

## PR selection and authorization

**Temporary pause:** The Vertex native, full Bedrock document, and mixed-provider bundle rows remain
omitted from the pull request matrix while credentials and model access are restored. A separate
Bedrock IAM document-tool-result row runs only the `document-tool-results` tests with the AWS IAM
access and secret keys. It does not run the Bedrock API-key or Mantle rows, multimodal user-document
tests, or bundle tests. OpenAI native, OpenAI documents, and Bedrock native remain enabled under the
existing authorization checks. The bundle job in
[`MERGE_QUEUE_HELM_TEST.yaml`](../../.github/workflows/MERGE_QUEUE_HELM_TEST.yaml) is also skipped.
Credential restoration and model access are tracked in
[camunda/c8-cross-component-e2e-tests#4770](https://github.com/camunda/c8-cross-component-e2e-tests/issues/4770).
Registry validation and deterministic tests remain enabled. The result summary lists the temporary
skips and marks provider coverage as incomplete rather than treating those rows as missing artifacts.

Each paused row retains `ci: true` and its required capability definitions in
[`registry.json`](connectors-e2e-test-agentic-ai-real-llm/src/test/resources/ai-agent-cpt/registry.json).
Its non-empty `skipReason` omits it from execution and explains the coverage gap in the summary.
To roll out the pause, merge this change and update each affected pull request branch with it before
reapplying the opt-in label. The workflow loads the registry and reporting helpers from the pull
request head, so older heads still run the old matrix. Rerunning an old workflow run does not apply
the new policy. The same branch update is required when restoring rows.
After verifying each row's credentials and required model access, remove its `skipReason` to restore
it. Once Vertex works in the bundle, also remove `false &&` from the `run-ai-agent-cpt` condition in
[`MERGE_QUEUE_HELM_TEST.yaml`](../../.github/workflows/MERGE_QUEUE_HELM_TEST.yaml).
Remove this notice when all paused rows are restored. Keep the existing authorization checks.

[`AI_AGENT_CPT_PR.yml`](../../.github/workflows/AI_AGENT_CPT_PR.yml) classifies same-repository pull
requests on opening, reopening, pushing, and labeling. Its summary distinguishes:

| State | Meaning |
|---|---|
| Not affected | No curated path matched. Paid jobs do not run. |
| Affected, waiting for authorization | Relevant paths changed, but this event does not authorize paid jobs. |
| Affected and authorized | Applying `ai-agent-model-e2e-test` authorizes paid jobs for that event's head commit. |

Review the head before applying the label: the run gets live-provider credentials. The label does not
protect against malicious same-repository workflow changes. Fork pull requests do not run these jobs.

After a push, remove and reapply the label. Leaving it attached does not authorize later commits.
Check the run's head commit and each matrix result. A green classification job with skipped provider
jobs is not a passing provider run.

The classification uses the curated impact map, including shared dependencies and test infrastructure.
Matrix execution is capped at four concurrent legs. CI selects the bundle-backed `AiAgentE2ETestIT` by class
with `-Dit.test`, and the native capability legs, including `DocumentToolCallResultsIT`, by their JUnit groups.

## Run one native capability from the host

Start at the repository root with JDK 21, Node.js 24, a working Docker-compatible runtime, and
`element-templates-cli` on `PATH` at the version pinned in
[`package.json`](../../.github/workflows/package.json). Use Maven settings with access to the
repository's required artifacts. If reactor dependencies are not installed locally, build them
without running tests:

```bash
./mvnw install -pl connectors-e2e-test/connectors-e2e-test-agentic-ai/connectors-e2e-test-agentic-ai-real-llm \
  -am -DskipTests -DskipChecks
```

Load `OPENAI_API_KEY` through your authorized local secret-access method, not the CI AppRole or shell
history. This command runs the OpenAI group's core capability against paid APIs:

```bash
RUN_NATIVE_LLM_E2E=true \
REQUIRE_NATIVE_LLM_PROVIDER=true \
REAL_LLM_PROVIDER_GROUP=openai \
./mvnw verify -pl connectors-e2e-test/connectors-e2e-test-agentic-ai/connectors-e2e-test-agentic-ai-real-llm \
  -Pit-real-llm -Dgroups=core-smoke
```

Keep both `true` flags: `RUN_NATIVE_LLM_E2E` enables live classes; `REQUIRE_NATIVE_LLM_PROVIDER`
fails on an empty provider/capability selection. It does not require every catalog row.
Without a provider group, all eligible rows with available credentials can run.

Check provider labels in the output and this run's reports under
`connectors-e2e-test/connectors-e2e-test-agentic-ai/connectors-e2e-test-agentic-ai-real-llm/target/failsafe-reports`; do not count old reports.
Require positive test counts with no failures, errors, or unexpected skips. `BUILD SUCCESS` alone
does not prove live coverage.

### Other selections

Change the host command as follows:

- **Provider group**: set `REAL_LLM_PROVIDER_GROUP` (locally or in CI) to `openai`, `vertex`, `bedrock`,
  `anthropic`, `mistral` or `local`.
- **Capability suite**: replace `core-smoke` with `structured-output`, `reasoning` or `multimodal-documents`. To
  debug one capability, run the matching test method instead of the whole class.
- **Structured-output class**: replace `-Dgroups=core-smoke` with
  `-Dit.test=RealProviderStructuredOutputE2ETestIT`.
- **Prompt caching**: Bedrock prompt caching runs in its provider shard. OpenAI and Gemini prompt caching stay
  manual because their cache placement is opportunistic: unset `REAL_LLM_PROVIDER_GROUP`, provide only the
  credentials of the provider under test, and use `-Dgroups=prompt-caching`.
- **Tool error flag**: `RealProviderToolErrorFlagE2ETestIT` uses the `core-smoke` group and runs for the Bedrock Mantle
  row in the `bedrock` shard. The `anthropic-v2/claude-sonnet-5-5` row and the Anthropic Foundry row are manual only:
  set `ANTHROPIC_API_KEY`, or `ANTHROPIC_FOUNDRY_API_KEY` and `ANTHROPIC_FOUNDRY_ENDPOINT`, set
  `REAL_LLM_PROVIDER_GROUP` to `anthropic`, and run with `-Dgroups=core-smoke`. The `claude-sonnet-4-6` row and the
  Foundry client credentials row have no capability, because they use the same converter as the rows above.
- **Tool-result documents**: use `-Dgroups=document-tool-results` and set the credentials of the rows to
  exercise. Always set `REAL_LLM_PROVIDER_GROUP` to the intended provider group; otherwise every row whose
  credentials are available can run. With `REAL_LLM_PROVIDER_GROUP=openai`, it selects only the OpenAI document
  rows. Its scenarios of `DocumentToolCallResultsIT` deterministically check the final response of the
  provider for the facts in every nested document, the bytes a tool with a document parameter receives, and
  the document the model returns, without a judge model. They check the outcome only, not the agent context:
  the deterministic e2e tests cover how the content reaches the model. The `it-real-llm` profile includes
  the class explicitly because it does not match the `*E2ETestIT` class pattern.

In a JetBrains IDE, create a JUnit run configuration for the capability-specific `*E2ETestIT` class. Set the same
environment variables in **Run configuration → Environment variables**, set the working directory to the
`connectors-e2e-test-agentic-ai-real-llm` module directory, and use its module classpath. Check the test output
for skipped parameterized invocations before treating a green IDE run as full provider coverage.

For a credential-free provider-selection check that does not call paid APIs:

```bash
./mvnw test -pl connectors-e2e-test/connectors-e2e-test-agentic-ai/connectors-e2e-test-agentic-ai-real-llm \
  -Dtest=RealProviderSelectionTest
```
