/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime;

import static io.camunda.connector.agenticai.aiagent.TestAgentExecutionContext.withConfiguration;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_CHAT_MODEL;
import static io.camunda.connector.agenticai.aiagent.TestMessagesFixture.TEST_SYSTEM_PROMPT;
import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.aiagent.api.document.ContentTreeDocumentWalker;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeTool;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolCall;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolContext;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolException;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolCallEffect;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentConfiguration;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.AgentInstanceKey;
import io.camunda.connector.agenticai.aiagent.model.AgentMetadata;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.outbound.JobContext;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.InlineDocument;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class RuntimeToolsTest {

  private static final AgentExecutionContext EXECUTION =
      withConfiguration(
          new AgentConfiguration(
              TEST_CHAT_MODEL, TEST_SYSTEM_PROMPT, castToNonNull(null), null, null, null, null));
  private static final AgentContext NEW_INSTANCE =
      AgentContext.empty().withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
  private static final AgentContext WITHOUT_FEATURES = AgentContext.empty();

  private static final String ALWAYS = "acme_always";
  private static final String WITH_INSTANCE_KEY_ONLY = "acme_instance_key";

  private static final RuntimeTool NOTE_TOOL =
      StubRuntimeTool.of(
              "acme_note",
              (context, call) -> {
                final var text = call.arguments().get("text");
                if ("reject".equals(text)) {
                  throw new RuntimeToolException("This note is not allowed.");
                }
                if ("explode".equals(text)) {
                  throw new IllegalStateException("unexpected failure");
                }
                if (text == null || text.toString().isBlank()) {
                  return RuntimeToolResult.error("The note must not be blank.");
                }
                return RuntimeToolResult.success("Saved note: " + text);
              })
          .enabledWhen(RuntimeToolContext::tracksDocuments);

  private final RuntimeTools tools = toolsOf(NOTE_TOOL);

  private static RuntimeTools toolsOf(RuntimeTool... tools) {
    return new RuntimeTools(
        List.of(tools),
        TestObjectMapperSupplier.INSTANCE,
        new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE));
  }

  private static RuntimeTool tool(String name, Predicate<RuntimeToolContext> enabled) {
    return StubRuntimeTool.of(name, (context, call) -> RuntimeToolResult.success(name))
        .enabledWhen(enabled);
  }

  private static AgentContext withInstanceKey(long key) {
    return NEW_INSTANCE.withMetadata(new AgentMetadata(1L, 2L, new AgentInstanceKey(key), null));
  }

  private static List<String> names(List<ToolDefinition> definitions) {
    return definitions.stream().map(ToolDefinition::name).toList();
  }

  private static ToolCall note(String id, String text) {
    return new ToolCall(id, "acme_note", Map.of("text", text)).withKind(ToolKind.RUNTIME);
  }

  private static ToolCall runtimeCall(String id, String name, Map<String, Object> arguments) {
    return new ToolCall(id, name, arguments).withKind(ToolKind.RUNTIME);
  }

  private static String text(RuntimeToolExecution execution) {
    final var result = execution.toolCallResult();
    assertThat(result.content()).singleElement().isInstanceOf(TextContent.class);
    return ((TextContent) result.content().getFirst()).text();
  }

  private static List<RuntimeToolExecution> execute(
      RuntimeTools tools, AgentExecutionContext executionContext, ToolCall... calls) {
    return tools.execute(executionContext, NEW_INSTANCE, List.of(calls));
  }

  private final RuntimeTools registered =
      toolsOf(
          tool(ALWAYS, context -> true),
          tool(WITH_INSTANCE_KEY_ONLY, context -> context.agentInstanceKey().isPresent()));

  @Test
  void offersOnlyTheToolsEnabledForTheAgentInstance() {
    assertThat(names(registered.enabledDefinitions(EXECUTION, NEW_INSTANCE)))
        .containsExactly(ALWAYS);
    assertThat(names(registered.enabledDefinitions(EXECUTION, withInstanceKey(42L))))
        .containsExactlyInAnyOrder(ALWAYS, WITH_INSTANCE_KEY_ONLY);
  }

  @Test
  void offersNoToolToAnAgentWithoutTheRuntimeToolsFeature() {
    assertThat(registered.enabledDefinitions(EXECUTION, WITHOUT_FEATURES)).isEmpty();
  }

  @Test
  void offersTheRuntimeDefinitionsWithTheRuntimeKind() {
    assertThat(registered.enabledDefinitions(EXECUTION, withInstanceKey(42L)))
        .extracting(ToolDefinition::kind)
        .containsOnly(ToolKind.RUNTIME);
  }

  @Test
  void aToolCanBeEnabledOnlyWithAFeatureOfTheAgentInstance() {
    final var featured = toolsOf(tool("acme_featured", context -> context.supports("acme")));
    final var withFeature = AgentContext.empty().withFeatures(List.of("runtimeTools", "acme"));

    assertThat(featured.enabledDefinitions(EXECUTION, NEW_INSTANCE)).isEmpty();
    assertThat(names(featured.enabledDefinitions(EXECUTION, withFeature)))
        .containsExactly("acme_featured");
  }

  private static final ToolDefinition UPLOAD =
      ToolDefinition.runtime(
          "acme_upload",
          null,
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("doc", AgentDocumentHandle.schema("The file"))));

  private static final AgentContext UNTRACKED =
      AgentContext.empty().withFeatures(List.of(AgentFeatures.RUNTIME_TOOLS));

  @Test
  void
      aToolWithADocumentParameterThatIsNotEnabledForAnAgentThatDoesNotTrackItsDocumentsIsNotOffered() {
    final var uploading =
        toolsOf(
            StubRuntimeTool.of(UPLOAD, (context, call) -> RuntimeToolResult.success("ok"))
                .enabledWhen(context -> context.tracksDocuments()));

    assertThat(uploading.enabledDefinitions(EXECUTION, UNTRACKED)).isEmpty();
    assertThat(names(uploading.enabledDefinitions(EXECUTION, NEW_INSTANCE)))
        .containsExactly("acme_upload");
  }

  @Test
  void keepsTheRegistrationOrderOfTheEnabledTools() {
    final var ordered =
        toolsOf(
            tool("acme_c", context -> true),
            tool("acme_hidden", context -> false),
            tool("acme_a", context -> true),
            tool("acme_b", context -> true));

    assertThat(names(ordered.enabledDefinitions(EXECUTION, NEW_INSTANCE)))
        .containsExactly("acme_c", "acme_a", "acme_b");
  }

  @Test
  void rejectsABlankToolName() {
    final var blank = StubRuntimeTool.of(" ", (context, call) -> castToNonNull(null));

    assertThatThrownBy(() -> toolsOf(blank))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("non-blank");
  }

  @Test
  void rejectsAToolWhoseDefinitionDoesNotDeclareTheRuntimeKind() {
    final var process =
        StubRuntimeTool.of(
            ToolDefinition.builder().name("acme_process").inputSchema(Map.of()).build(),
            (context, call) -> castToNonNull(null));

    assertThatThrownBy(() -> toolsOf(process))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("acme_process")
        .hasMessageContaining("RUNTIME");
  }

  @Test
  void rejectsDuplicateToolNames() {
    final var first = StubRuntimeTool.of("acme_lookup", (context, call) -> castToNonNull(null));
    final var second = StubRuntimeTool.of("acme_lookup", (context, call) -> castToNonNull(null));

    assertThatThrownBy(() -> toolsOf(first, second))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("acme_lookup");
  }

  @Test
  void readsTheDefinitionOfAToolOnceAndOffersTheCachedDefinition() {
    final var reads = new AtomicInteger();
    final var definition = ToolDefinition.runtime("acme_counted", "d", Map.of("type", "object"));
    final RuntimeTool counting =
        new RuntimeTool() {
          @Override
          public ToolDefinition definition() {
            reads.incrementAndGet();
            return definition;
          }

          @Override
          public RuntimeToolResult call(RuntimeToolContext context, RuntimeToolCall call) {
            return RuntimeToolResult.success("ok");
          }
        };
    final var counted = toolsOf(counting);

    final var first = counted.enabledDefinitions(EXECUTION, NEW_INSTANCE);
    final var second = counted.enabledDefinitions(EXECUTION, NEW_INSTANCE);

    assertThat(first).containsExactly(definition);
    assertThat(second).containsExactly(definition);
    assertThat(reads).hasValue(1);
  }

  @Test
  void executesARuntimeToolAndReturnsItsResult() {
    final var call = note("n1", "buy milk");

    final var executions = execute(tools, EXECUTION, call);

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> {
          assertThat(execution.call()).isEqualTo(call);
          assertThat(execution.toolCallResult().id()).isEqualTo("n1");
          assertThat(execution.toolCallResult().name()).isEqualTo("acme_note");
          assertThat(text(execution)).isEqualTo("Saved note: buy milk");
          assertThat(execution.toolCallResult().elementId()).isNull();
        });
  }

  @Test
  void keepsTheTimesTheCallStartedAndCompleted() {
    final var before = OffsetDateTime.now(ZoneId.systemDefault());

    final var executions = execute(tools, EXECUTION, note("n1", "a"));

    final var after = OffsetDateTime.now(ZoneId.systemDefault());
    assertThat(executions)
        .singleElement()
        .satisfies(execution -> {
          assertThat(execution.startedAt()).isBetween(before, after);
          assertThat(execution.completedAt()).isBetween(execution.startedAt(), after);
          assertThat(execution.toolCallResult().completedAt()).isEqualTo(execution.completedAt());
        });
  }

  @Test
  void returnsTheContentTheToolReturnedInTheOrderItReturnedIt() {
    final var document =
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
            .create(
                DocumentCreationRequest.from("report".getBytes(StandardCharsets.UTF_8))
                    .contentType("text/plain")
                    .fileName("report.txt")
                    .build());
    final var content =
        List.<Content>of(
            TextContent.textContent("Here is the report"),
            ObjectContent.objectContent(Map.of("size", 6)),
            DocumentContent.documentContent(document));
    final var tool =
        StubRuntimeTool.of("acme_report", (context, call) -> RuntimeToolResult.success(content));

    final var executions =
        execute(toolsOf(tool), EXECUTION, runtimeCall("r1", "acme_report", Map.of()));

    assertThat(executions)
        .singleElement()
        .satisfies(execution ->
            assertThat(execution.toolCallResult().content()).containsExactlyElementsOf(content));
  }

  record Attachment(String title, Document file) {}

  @Test
  void returnsAnObjectAsPlainJsonValuesThatKeepTheDocumentsOfARecord() {
    final var document =
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
            .create(
                DocumentCreationRequest.from("report".getBytes(StandardCharsets.UTF_8))
                    .contentType("text/plain")
                    .fileName("report.txt")
                    .build());
    final var tool =
        StubRuntimeTool.of(
            "acme_attach",
            (context, call) ->
                RuntimeToolResult.success(
                    List.of(
                        ObjectContent.objectContent(
                            Map.of("attachments", List.of(new Attachment("Report", document)))))));

    final var executions =
        execute(toolsOf(tool), EXECUTION, runtimeCall("a1", "acme_attach", Map.of()));

    final var content = executions.getFirst().toolCallResult().content();
    assertThat(content)
        .containsExactly(
            ObjectContent.objectContent(
                Map.of("attachments", List.of(Map.of("title", "Report", "file", document)))));
    assertThat(
            ContentTreeDocumentWalker.extractDocumentsFromContent(
                ((ObjectContent) content.getFirst()).content()))
        .containsExactly(document);
  }

  @Test
  void executesTheCallsInTheOrderOfTheCallsOneAfterTheOther() {
    final var order = new ArrayList<String>();
    final var tool =
        StubRuntimeTool.of(
            "acme_order",
            (context, call) -> {
              order.add(call.id());
              return RuntimeToolResult.success(call.id());
            });
    final var calls =
        List.of(
            runtimeCall("c1", "acme_order", Map.of()),
            runtimeCall("c2", "acme_order", Map.of()),
            runtimeCall("c3", "acme_order", Map.of()));

    final var executions = toolsOf(tool).execute(EXECUTION, NEW_INSTANCE, calls);

    assertThat(order).containsExactly("c1", "c2", "c3");
    assertThat(executions)
        .extracting(execution -> execution.toolCallResult().id())
        .containsExactly("c1", "c2", "c3");
    assertThat(executions).extracting(RuntimeToolExecution::completedAt).isSorted();
  }

  @Test
  void givesACallOfAToolThatIsNotEnabledWhenItIsExecutedAnErrorResult() {
    final var executions = tools.execute(EXECUTION, UNTRACKED, List.of(note("n1", "a")));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> {
          assertThat(execution.toolCallResult().id()).isEqualTo("n1");
          assertThat(text(execution)).isEqualTo("The tool 'acme_note' is not available.");
          assertThat(execution.startedAt()).isNotNull();
          assertThat(execution.completedAt()).isNotNull();
        });
  }

  @Test
  void givesACallOfAToolThatIsNotRegisteredAnErrorResult() {
    final var executions = execute(tools, EXECUTION, runtimeCall("u1", "acme_unknown", Map.of()));

    assertThat(executions)
        .singleElement()
        .satisfies(execution ->
            assertThat(text(execution)).isEqualTo("The tool 'acme_unknown' is not available."));
  }

  @Test
  void givesACallOfAnAgentWithoutTheRuntimeToolsFeatureAnErrorResult() {
    final var executions = tools.execute(EXECUTION, WITHOUT_FEATURES, List.of(note("n1", "a")));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> assertThat(text(execution)).contains("is not available"));
  }

  @Test
  void executesACustomToolOnlyForAgentsThatHaveTheFeatureItNeeds() {
    final var tool =
        StubRuntimeTool.of("acme_featured", (context, call) -> RuntimeToolResult.success("ok"))
            .enabledWhen(context -> context.supports("acme"));
    final var call = runtimeCall("f1", "acme_featured", Map.of());
    final var withFeature = AgentContext.empty().withFeatures(List.of("runtimeTools", "acme"));

    final var without = toolsOf(tool).execute(EXECUTION, NEW_INSTANCE, List.of(call));
    final var with = toolsOf(tool).execute(EXECUTION, withFeature, List.of(call));

    assertThat(without)
        .singleElement()
        .satisfies(execution -> assertThat(text(execution)).contains("is not available"));
    assertThat(with)
        .singleElement()
        .satisfies(execution -> assertThat(text(execution)).isEqualTo("ok"));
  }

  @Test
  void keepsTheMessageOfAnErrorResultOfATool() {
    final var executions = execute(tools, EXECUTION, note("n1", " "));

    assertThat(executions)
        .singleElement()
        .satisfies(
            execution -> assertThat(text(execution)).isEqualTo("The note must not be blank."));
  }

  @Test
  void turnsARuntimeToolExceptionIntoAnErrorResultWithItsMessage() {
    final var executions = execute(tools, EXECUTION, note("n1", "reject"));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> assertThat(text(execution)).isEqualTo("This note is not allowed."));
  }

  @Test
  void givesArgumentsOfTheWrongTypeAnErrorResultTheModelCanActOn() {
    record Args(int limit) {}
    final var tool =
        StubRuntimeTool.of(
            "acme_limited",
            (context, call) -> {
              call.argumentsAs(Args.class);
              return RuntimeToolResult.success("never");
            });

    final var executions =
        execute(
            toolsOf(tool), EXECUTION, runtimeCall("l1", "acme_limited", Map.of("limit", "many")));

    assertThat(executions)
        .singleElement()
        .satisfies(execution ->
            assertThat(text(execution)).isEqualTo("Invalid arguments for tool 'acme_limited'."));
  }

  @Test
  void anUnexpectedExceptionOfAToolPropagates() {
    final var call = note("n1", "explode");

    assertThatThrownBy(() -> execute(tools, EXECUTION, call))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("unexpected failure");
  }

  @Test
  void aToolThatReturnsNoResultFailsTheJob() {
    final var tool = StubRuntimeTool.of("acme_null", (context, call) -> castToNonNull(null));
    final var call = runtimeCall("c1", "acme_null", Map.of());

    assertThatThrownBy(() -> execute(toolsOf(tool), EXECUTION, call))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("acme_null");
  }

  @Test
  void aToolIsEnabledAndCalledWithTheJobAndTheDocumentFactoryOfTheExecution() {
    final var jobContext = mock(JobContext.class);
    final var documentFactory = mock(DocumentFactory.class);
    final var executionContext = mock(AgentExecutionContext.class);
    when(executionContext.jobContext()).thenReturn(jobContext);
    when(executionContext.documentFactory()).thenReturn(documentFactory);
    final var seen = new ArrayList<RuntimeToolContext>();
    final var recording =
        toolsOf(
            StubRuntimeTool.of(
                    "acme_recording",
                    (context, call) -> {
                      seen.add(context);
                      return RuntimeToolResult.success("recorded");
                    })
                .enabledWhen(context -> seen.add(context)));

    recording.enabledDefinitions(executionContext, NEW_INSTANCE);
    recording.execute(
        executionContext, NEW_INSTANCE, List.of(runtimeCall("r1", "acme_recording", Map.of())));

    // once for the offer, and once for the check and once for the call of the execution
    assertThat(seen).hasSize(3);
    assertThat(seen)
        .allSatisfy(context -> {
          assertThat(context.jobContext()).isSameAs(jobContext);
          assertThat(context.documentFactory()).isSameAs(documentFactory);
        });
  }

  @Test
  void aToolSeesTheKeyOfTheAgentInstanceOnlyOnceTheEngineCreatedIt() {
    final var seen = new ArrayList<Optional<AgentInstanceKey>>();
    final var reading =
        toolsOf(
            StubRuntimeTool.of(
                "acme_reading",
                (context, call) -> {
                  seen.add(context.agentInstanceKey());
                  return RuntimeToolResult.success("read");
                }));
    final var calls = List.of(runtimeCall("r1", "acme_reading", Map.of()));

    reading.execute(EXECUTION, NEW_INSTANCE, calls);
    reading.execute(EXECUTION, withInstanceKey(42L), calls);

    assertThat(seen).containsExactly(Optional.empty(), Optional.of(new AgentInstanceKey(42L)));
  }

  @Test
  void anEmptyBatchHasNoExecutions() {
    assertThat(tools.execute(EXECUTION, NEW_INSTANCE, List.of())).isEmpty();
  }

  @Test
  void aToolCanBeEnabledOnlyWhileTheAgentKnowsADocument() {
    final var tool = tool("acme_documents", context -> !context.documents().ids().isEmpty());
    final var needsDocuments = toolsOf(tool);
    final var knowingADocument = knowing(createDocument("report", "report.txt"));

    assertThat(needsDocuments.enabledDefinitions(EXECUTION, NEW_INSTANCE)).isEmpty();
    assertThat(needsDocuments.enabledDefinitions(EXECUTION, knowingADocument))
        .containsExactly(tool.definition());
  }

  @Test
  void aToolListsTheDocumentsTheAgentKnowsInRegistrationOrderAndReadsThemByTheirId() {
    final var report = createDocument("report", "report.txt");
    final var summary = createDocument("summary", "summary.txt");
    final var seen = new ArrayList<Object>();
    final var reading =
        StubRuntimeTool.of(
            "acme_reading",
            (context, call) -> {
              seen.add(context.documents().ids());
              final var found = context.documents().get(AgentDocumentId.of(report)).orElseThrow();
              seen.add(new String(found.asByteArray(), StandardCharsets.UTF_8));
              seen.add(found.metadata().getFileName());
              seen.add(context.documents().get(AgentDocumentId.of("unknown")));
              return RuntimeToolResult.success("read");
            });

    toolsOf(reading)
        .execute(
            EXECUTION,
            knowing(summary, report),
            List.of(runtimeCall("r1", "acme_reading", Map.of())));

    assertThat(seen)
        .containsExactly(
            List.of(AgentDocumentId.of(summary), AgentDocumentId.of(report)),
            "report",
            "report.txt",
            Optional.empty());
  }

  @Test
  void aCallIsExecutedWithTheDocumentsOfItsRoundAndNotOfTheOffer() {
    final var report = createDocument("report", "report.txt");
    final var reading =
        StubRuntimeTool.of(
                "acme_reading",
                (context, call) ->
                    RuntimeToolResult.success(
                        context
                            .documents()
                            .get(context.documents().ids().getFirst())
                            .orElseThrow()
                            .metadata()
                            .getFileName()))
            .enabledWhen(context -> !context.documents().ids().isEmpty());
    final var tools = toolsOf(reading);

    // the tool is not offered while the agent knows no document: a later round registers one
    assertThat(tools.enabledDefinitions(EXECUTION, NEW_INSTANCE)).isEmpty();
    final var executions =
        tools.execute(
            EXECUTION, knowing(report), List.of(runtimeCall("r1", "acme_reading", Map.of())));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> assertThat(text(execution)).isEqualTo("report.txt"));
  }

  @Test
  void anAgentWithoutTheDocumentsFeatureHasNoDocumentForAnId() {
    final var seen = new ArrayList<Object>();
    final var reading =
        StubRuntimeTool.of(
            "acme_reading",
            (context, call) -> {
              seen.add(context.documents().get(AgentDocumentId.of("doc_000000000000")));
              return RuntimeToolResult.success("read");
            });

    toolsOf(reading)
        .execute(
            EXECUTION,
            AgentContext.empty().withFeatures(List.of(AgentFeatures.RUNTIME_TOOLS)),
            List.of(runtimeCall("r1", "acme_reading", Map.of())));

    assertThat(seen).containsExactly(Optional.empty());
  }

  @Test
  void anAgentDocumentInAResultFailsTheJob() {
    final var report = createDocument("report", "report.txt");
    final var leaking =
        StubRuntimeTool.of(
            "acme_leaking",
            (context, call) ->
                RuntimeToolResult.success(
                    List.of(
                        ObjectContent.objectContent(
                            Map.of(
                                "file",
                                AgentDocument.of(
                                    report,
                                    AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))))));
    final var tools = toolsOf(leaking);
    final var agentContext = knowing(report);
    final var calls = List.of(runtimeCall("l1", "acme_leaking", Map.of()));

    assertThatThrownBy(() -> tools.execute(EXECUTION, agentContext, calls))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "The runtime tool 'acme_leaking' returned the agent document '%s' in its result; a result holds the document of the connector SDK (documents().get(id))"
                .formatted(AgentDocumentId.of(report).value()));
  }

  @Test
  void aKnownDocumentInAResultKeepsItsEntry() {
    final var report = createDocument("report", "report.txt");
    final var id = AgentDocumentId.of(report);
    final var returning =
        StubRuntimeTool.of(
            "acme_returning",
            (context, call) ->
                RuntimeToolResult.success(
                    List.of(
                        DocumentContent.documentContent(
                            context.documents().get(id).orElseThrow()))));

    final var executions =
        toolsOf(returning)
            .execute(
                EXECUTION, knowing(report), List.of(runtimeCall("r1", "acme_returning", Map.of())));

    assertThat(executions.getFirst().toolCallResult().content())
        .singleElement()
        .isInstanceOfSatisfying(
            DocumentContent.class,
            content -> assertThat(AgentDocumentId.of(content.document())).isEqualTo(id));
  }

  @Test
  void theCallsOfABatchSeeTheDocumentsKnownAtTheStartAndNotTheOnesAnotherCallReturned() {
    final var report = createDocument("report", "report.txt");
    final var counting =
        StubRuntimeTool.of(
            "acme_count",
            (context, call) ->
                RuntimeToolResult.success("documents: " + context.documents().ids().size()));
    final var batch = toolsOf(new SaveNoteTool(), counting);

    final var executions =
        batch.execute(
            EXECUTION,
            knowing(report),
            List.of(
                runtimeCall("n1", SaveNoteTool.NAME, Map.of("text", "a")),
                runtimeCall("c1", "acme_count", Map.of()),
                runtimeCall("n2", SaveNoteTool.NAME, Map.of("text", "b"))));

    // the second note is numbered like the first one: neither call saw the document of the other
    assertThat(executions).hasSize(3);
    assertSavedNoteOne(executions.get(0), "a");
    assertThat(executions.get(1).result())
        .isEqualTo(RuntimeToolResult.success(List.of(TextContent.textContent("documents: 1"))));
    assertSavedNoteOne(executions.get(2), "b");
  }

  private static void assertSavedNoteOne(RuntimeToolExecution execution, String text) {
    assertThat(execution.result()).isInstanceOf(RuntimeToolResult.Success.class);
    assertThat(((RuntimeToolResult.Success) execution.result()).effects()).isEmpty();
    final var content = execution.result().content();
    assertThat(content).hasSize(2);
    assertThat(content.get(0)).isEqualTo(TextContent.textContent("Saved note #1"));
    assertThat(content.get(1))
        .isInstanceOfSatisfying(
            DocumentContent.class,
            block -> {
              assertThat(block.metadata()).isNull();
              assertThat(block.document().metadata().getFileName()).isEqualTo("note-1.txt");
              assertThat(block.document().metadata().getContentType()).isEqualTo("text/plain");
              assertThat(new String(block.document().asByteArray(), StandardCharsets.UTF_8))
                  .isEqualTo(text);
            });
  }

  @Test
  void returnsTheDocumentsOfAResultAsTheyAreAndRegistersNone() {
    final var agentContext = knowing();
    final List<Content> content =
        List.of(
            TextContent.textContent("Saved the note"),
            DocumentContent.documentContent(new InlineDocument("a", "note-1.txt", "text/plain")));
    final var notes =
        StubRuntimeTool.of("acme_notes", (context, call) -> RuntimeToolResult.success(content));

    final var executions =
        toolsOf(notes)
            .execute(EXECUTION, agentContext, List.of(runtimeCall("n1", "acme_notes", Map.of())));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> assertThat(execution.result().content()).isEqualTo(content));
    // the agent context is the one the tools were given
    assertThat(agentContext.documents().all()).isEmpty();
  }

  @Test
  void theExecutionKeepsTheEffectsOfASuccessfulResultAndNoneOfAnErrorResult() {
    final var report = createDocument("report", "report.txt");
    final var id = AgentDocumentId.of(report);
    final var loading =
        StubRuntimeTool.of(
            "acme_load",
            (context, call) ->
                RuntimeToolResult.success("ok").withEffect(ToolCallEffect.addDocumentContent(id)));
    final var failing =
        StubRuntimeTool.of("acme_fail", (context, call) -> RuntimeToolResult.error("no"));

    final var executions =
        toolsOf(loading, failing)
            .execute(
                EXECUTION,
                knowing(report),
                List.of(
                    runtimeCall("l1", "acme_load", Map.of()),
                    runtimeCall("f1", "acme_fail", Map.of())));

    assertThat(executions)
        .extracting(RuntimeToolExecution::result)
        .containsExactly(
            RuntimeToolResult.success("ok").withEffect(ToolCallEffect.addDocumentContent(id)),
            RuntimeToolResult.error("no"));
  }

  // document parameters

  private static final String BOGUS_FILE =
      "Parameter 'file' must be the handle of a document from the conversation: a JSON object such as"
          + " {\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_…\"}.";

  private static final String UNKNOWN_FILE = rejection("file", "doc_000000000000");

  private static String rejection(String path, String id) {
    return ("Parameter '%s' has the id '%s', but the conversation has no document with this id."
            + " Pass the handle of a document from the conversation: a JSON object such as"
            + " {\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_…\"}.")
        .formatted(path, id);
  }

  private static ToolDefinition definitionOf(String name, Map<String, Object> properties) {
    return ToolDefinition.runtime(name, null, Map.of("type", "object", "properties", properties));
  }

  private static AgentContext knowing(Document... documents) {
    return NEW_INSTANCE.withDocuments(
        AgentDocuments.empty()
            .register(
                Arrays.stream(documents)
                    .map(document ->
                        AgentDocument.of(
                            document, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))
                    .toList()));
  }

  private static AgentContext knowingWithDocumentsFeature(Document... documents) {
    return knowing(documents).withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
  }

  private static Map<String, Object> handleOf(Document document) {
    return Map.of(
        "type", "camunda.agenticai.documentHandle", "id", AgentDocumentId.of(document).value());
  }

  @Test
  void handsTheIdsOfTheDocumentParametersToARuntimeToolAfterCheckingThem() {
    final var report = createDocument("report", "report.txt");
    final var received = new ArrayList<Object>();
    record Args(AgentDocumentId file, List<String> files) {}
    final var tool =
        StubRuntimeTool.of(
            definitionOf(
                "c8__read_file",
                Map.of(
                    "file",
                    AgentDocumentHandle.schema("The file"),
                    "files",
                    Map.of("type", "array", "items", Map.of("type", "string")))),
            (context, call) -> {
              final var args = call.argumentsAs(Args.class);
              received.add(args.file());
              received.add(args.files());
              return RuntimeToolResult.success("read");
            });

    final var call = runtimeCall("r1", "c8__read_file", Map.of("file", handleOf(report)));

    final var executions =
        toolsOf(tool).execute(EXECUTION, knowingWithDocumentsFeature(report), List.of(call));

    assertThat(executions)
        .extracting(RuntimeToolExecution::call, RuntimeToolExecution::result)
        .containsExactly(tuple(call, RuntimeToolResult.success("read")));
    assertThat(received).containsExactly(AgentDocumentId.of(report), null);
  }

  @Test
  void handsTheIdOfAHandleWithMoreFieldsAndKeepsTheOtherArguments() {
    final var report = createDocument("report", "report.txt");
    final var received = new ArrayList<Object>();
    final var tool =
        StubRuntimeTool.of(
            definitionOf("c8__read_file", Map.of("file", AgentDocumentHandle.schema("The file"))),
            (context, call) -> {
              received.add(call.arguments());
              return RuntimeToolResult.success("read");
            });
    final var arguments =
        Map.<String, Object>of(
            "file",
            Map.of(
                "type",
                "camunda.agenticai.documentHandle",
                "id",
                AgentDocumentId.of(report).value(),
                "fileName",
                "report.txt"),
            "other",
            "kept");

    final var call = runtimeCall("r1", "c8__read_file", arguments);

    final var executions =
        toolsOf(tool).execute(EXECUTION, knowingWithDocumentsFeature(report), List.of(call));

    assertThat(executions)
        .extracting(RuntimeToolExecution::call, RuntimeToolExecution::result)
        .containsExactly(tuple(call, RuntimeToolResult.success("read")));
    assertThat(received)
        .containsExactly(Map.of("file", AgentDocumentId.of(report), "other", "kept"));
  }

  @Test
  void aCallWithAnInvalidDocumentParameterGetsAnErrorResultAndDoesNotRunTheTool() {
    final var runs = new AtomicInteger();
    final var tool =
        StubRuntimeTool.of(
            definitionOf("c8__read_file", Map.of("file", AgentDocumentHandle.schema("The file"))),
            (context, call) -> {
              runs.incrementAndGet();
              return RuntimeToolResult.success("read");
            });
    final var call = runtimeCall("r1", "c8__read_file", Map.of("file", "bogus"));

    final var executions =
        toolsOf(tool)
            .execute(
                EXECUTION,
                knowingWithDocumentsFeature(createDocument("known", "known.txt")),
                List.of(call));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> {
          assertThat(execution.call()).isEqualTo(call);
          assertThat(execution.result()).isEqualTo(RuntimeToolResult.error(BOGUS_FILE));
        });
    assertThat(runs).hasValue(0);
  }

  @Test
  void checksTheDocumentParametersWithTheDefinitionTheToolIsRegisteredWith() {
    final var runs = new AtomicInteger();
    final var withoutDocumentParameter =
        definitionOf("c8__read_file", Map.of("file", Map.of("type", "string")));
    final var withDocumentParameter =
        definitionOf("c8__read_file", Map.of("file", AgentDocumentHandle.schema("The file")));
    final var definitions = new ArrayDeque<>(List.of(withoutDocumentParameter));
    final RuntimeTool changing =
        new RuntimeTool() {
          @Override
          public ToolDefinition definition() {
            return definitions.isEmpty() ? withDocumentParameter : definitions.poll();
          }

          @Override
          public RuntimeToolResult call(RuntimeToolContext context, RuntimeToolCall call) {
            runs.incrementAndGet();
            return RuntimeToolResult.success("read");
          }
        };
    final var registeredTools = toolsOf(changing);
    assertThat(changing.definition()).isEqualTo(withDocumentParameter);

    final var call = runtimeCall("r1", "c8__read_file", Map.of("file", "bogus"));

    final var executions =
        registeredTools.execute(
            EXECUTION,
            knowingWithDocumentsFeature(createDocument("known", "known.txt")),
            List.of(call));

    assertThat(executions)
        .extracting(RuntimeToolExecution::call, RuntimeToolExecution::result)
        .containsExactly(tuple(call, RuntimeToolResult.success("read")));
    assertThat(runs).hasValue(1);
  }

  @Test
  void aCallWithAHandleOfAnUnknownDocumentGetsAnErrorResultAndDoesNotRunTheTool() {
    final var runs = new AtomicInteger();
    final var tool =
        StubRuntimeTool.of(
            definitionOf("c8__send", Map.of("file", AgentDocumentHandle.schema("The file"))),
            (context, call) -> {
              runs.incrementAndGet();
              return RuntimeToolResult.success("sent");
            });
    final var call =
        runtimeCall(
            "r1",
            "c8__send",
            Map.of(
                "file",
                Map.of("type", "camunda.agenticai.documentHandle", "id", "doc_000000000000")));

    final var executions =
        toolsOf(tool)
            .execute(
                EXECUTION,
                knowingWithDocumentsFeature(createDocument("known", "known.txt")),
                List.of(call));

    assertThat(executions)
        .singleElement()
        .satisfies(execution -> {
          assertThat(execution.call()).isEqualTo(call);
          assertThat(execution.result()).isEqualTo(RuntimeToolResult.error(UNKNOWN_FILE));
        });
    assertThat(runs).hasValue(0);
  }
}
