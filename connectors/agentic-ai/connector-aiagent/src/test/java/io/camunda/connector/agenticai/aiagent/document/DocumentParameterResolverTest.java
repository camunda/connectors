/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter.Resolution;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import io.camunda.connector.runtime.core.intrinsic.DisabledIntrinsicFunctionExecutor;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DocumentParameterResolverTest {

  private final DocumentParameterResolver resolver =
      new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE);

  private final Document first = createDocument("first", "first.txt");
  private final Document second = createDocument("second", "second.txt");
  private final AgentDocuments documents =
      AgentDocuments.empty()
          .register(
              List.of(
                  AgentDocument.of(
                      first, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)),
                  AgentDocument.of(
                      second, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID))));

  private final AgentDocumentId firstId = AgentDocumentId.of(first);
  private final Map<String, Object> firstHandle = handle(firstId);

  private static Map<String, Object> handle(AgentDocumentId id) {
    return Map.of("type", "camunda.agenticai.documentHandle", "id", id.value());
  }

  private static String notAHandle(String path) {
    return ("Parameter '%s' must be the handle of a document from the conversation: a JSON object"
            + " such as {\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_…\"}.")
        .formatted(path);
  }

  private static String unknownId(String path, String id) {
    return ("Parameter '%s' has the id '%s', but the conversation has no document with this id."
            + " Pass the handle of a document from the conversation: a JSON object such as"
            + " {\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_…\"}.")
        .formatted(path, id);
  }

  private Map<String, Object> reference(AgentDocumentId id) {
    return TestDocuments.referenceJson(documents.find(id).orElseThrow());
  }

  @Test
  void replacesAHandleObjectWithTheDocumentReference() {
    final var result = resolve(Map.of("doc", firstHandle, "other", "kept"), object("doc", DOC));

    final var reference = (CamundaDocumentReference) first.reference();
    final var expectedReference =
        Map.of(
            "camunda.document.type",
            "camunda",
            "storeId",
            reference.getStoreId(),
            "documentId",
            reference.getDocumentId(),
            "contentHash",
            reference.getContentHash(),
            "metadata",
            Map.of("contentType", "text/plain", "fileName", "first.txt"));
    assertThat(result)
        .isEqualTo(new Resolution.Resolved(Map.of("doc", expectedReference, "other", "kept")));
  }

  @Test
  void replacesTheIdOfAKnownDocumentWithTheDocumentReference() {
    final var result = resolve(Map.of("doc", firstId.value()), object("doc", DOC));

    assertThat(result).isEqualTo(new Resolution.Resolved(Map.of("doc", reference(firstId))));
  }

  @Test
  void resolvesTheCallOfAToolOfTheProcessWithTheToolDefinitionOfTheAgentContext() {
    final var call = new ToolCall("call", "upload", Map.of("doc", firstHandle, "other", "kept"));

    final var result = resolveProcess(agentContext(), call);

    assertThat(result)
        .isEqualTo(new Resolution.Resolved(Map.of("doc", reference(firstId), "other", "kept")));
  }

  @Test
  void rejectsTheCallOfAToolOfTheProcessThatDoesNotNameAKnownDocument() {
    final var call =
        new ToolCall("call", "upload", Map.of("doc", handle(AgentDocumentId.of("nope"))));

    final var result = resolveProcess(agentContext(), call);

    assertThat(result).isEqualTo(new Resolution.Invalid(List.of(unknownId("doc", "nope"))));
  }

  @Test
  void resolvesTheArgumentsOfAnAdmittedCall() {
    final var call = new ToolCall("call", "upload", Map.of("doc", firstHandle, "other", "kept"));

    final var arguments =
        resolver.resolveArguments(agentContext(), definition("upload", object("doc", DOC)), call);

    assertThat(arguments).isEqualTo(Map.of("doc", reference(firstId), "other", "kept"));
  }

  @Test
  void rejectsNoCallWhoseDocumentParametersResolve() {
    final var call = new ToolCall("call", "upload", Map.of("doc", firstHandle));

    assertThat(resolver.rejection(agentContext(), definition("upload", object("doc", DOC)), call))
        .isEmpty();
  }

  @Test
  void rejectsACallWithAnInvalidDocumentParameterWithTheProblemsTheModelReads() {
    final var call =
        new ToolCall(
            "call",
            "upload-many",
            Map.of("docs", List.of(handle(AgentDocumentId.of("a")), "not a handle")));

    assertThat(
            resolver.rejection(
                agentContext(), definition("upload-many", object("docs", array(DOC))), call))
        .contains(unknownId("docs[0]", "a") + " " + notAHandle("docs[1]"));
  }

  @Test
  void failsToResolveTheArgumentsOfACallWithAnInvalidDocumentParameter() {
    final var call =
        new ToolCall("call", "upload", Map.of("doc", handle(AgentDocumentId.of("nope"))));

    assertThatThrownBy(() ->
            resolver.resolveArguments(
                agentContext(), definition("upload", object("doc", DOC)), call))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(
            "The call 'call' of the tool 'upload' was admitted, but its document parameters are invalid: "
                + unknownId("doc", "nope"));
  }

  @Test
  void leavesTheCallOfAToolWithoutDocumentParametersAsItIs() {
    final var call = new ToolCall("call", "weather", Map.of("doc", "nope"));

    final var result = resolveProcess(agentContext(), call);

    assertThat(result).isEqualTo(new Resolution.Resolved(call.arguments()));
  }

  @Test
  void resolvesTheCallOfARuntimeToolToTheIdsOfTheDocuments() {
    final var call = new ToolCall("call", "c8__read", Map.of("file", firstHandle, "other", "kept"));

    final var result =
        resolver.resolve(agentContext(), runtimeDefinition("c8__read", object("file", DOC)), call);

    assertThat(result).isEqualTo(new Resolution.Resolved(Map.of("file", firstId, "other", "kept")));
  }

  @Test
  void rejectsTheCallOfARuntimeToolThatDoesNotNameAKnownDocument() {
    final var call =
        new ToolCall("call", "c8__read", Map.of("file", handle(AgentDocumentId.of("none"))));

    final var result =
        resolver.resolve(agentContext(), runtimeDefinition("c8__read", object("file", DOC)), call);

    assertThat(result).isEqualTo(new Resolution.Invalid(List.of(unknownId("file", "none"))));
  }

  @Test
  void theKindOfTheToolDecidesWhatReplacesADocumentButNotWhetherTheCallIsValid() {
    final var schema = object("doc", DOC);
    final var processTool = definition("upload", schema);
    final var runtimeTool = runtimeDefinition("upload", schema);
    final var valid = new ToolCall("call", "upload", Map.of("doc", firstHandle));
    final var invalid =
        new ToolCall("call", "upload", Map.of("doc", handle(AgentDocumentId.of("nope"))));

    assertThat(resolver.resolve(agentContext(), processTool, valid))
        .isEqualTo(new Resolution.Resolved(Map.of("doc", reference(firstId))));
    assertThat(resolver.resolve(agentContext(), runtimeTool, valid))
        .isEqualTo(new Resolution.Resolved(Map.of("doc", firstId)));
    assertThat(resolver.resolve(agentContext(), processTool, invalid))
        .isEqualTo(new Resolution.Invalid(List.of(unknownId("doc", "nope"))));
    assertThat(resolver.resolve(agentContext(), runtimeTool, invalid))
        .isEqualTo(new Resolution.Invalid(List.of(unknownId("doc", "nope"))));
  }

  @Test
  void leavesTheCallOfARuntimeToolWithoutDocumentParametersAsItIs() {
    final var call = new ToolCall("call", "c8__read", Map.of("file", "bogus"));

    final var result =
        resolver.resolve(
            agentContext(),
            runtimeDefinition("c8__read", object("file", Map.of("type", "string"))),
            call);

    assertThat(result).isEqualTo(new Resolution.Resolved(call.arguments()));
  }

  @Test
  void theOutcomeIsTheSameEveryTimeItIsComputedFromTheSameContext() {
    final var call = new ToolCall("call", "upload", Map.of("doc", firstHandle));
    final var context = agentContext();

    final var expected = new Resolution.Resolved(Map.of("doc", reference(firstId)));
    assertThat(resolveProcess(context, call)).isEqualTo(expected);
    assertThat(resolveProcess(context, call)).isEqualTo(expected);
  }

  private AgentContext agentContext() {
    return AgentContext.empty()
        .withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
        .withDocuments(documents)
        .withToolDefinitions(
            List.of(
                definition("upload", object("doc", DOC)),
                definition("upload-many", object("docs", array(DOC))),
                definition("weather", object("doc", Map.of("type", "string")))));
  }

  private static ToolDefinition definition(String name, Map<String, Object> inputSchema) {
    return ToolDefinition.builder().name(name).inputSchema(inputSchema).build();
  }

  private static ToolDefinition runtimeDefinition(String name, Map<String, Object> inputSchema) {
    return ToolDefinition.runtime(name, null, inputSchema);
  }

  /** Resolves the call of a tool of the process with its definition in the agent context. */
  private Resolution resolveProcess(AgentContext context, ToolCall call) {
    final var definition =
        context.toolDefinitions().stream()
            .filter(candidate -> candidate.name().equals(call.name()))
            .findFirst()
            .orElseThrow();
    return resolver.resolve(context, definition, call);
  }

  private static final Map<String, Object> DOC = AgentDocumentHandle.schema(null);

  private static Map<String, Object> array(Map<String, Object> items) {
    return Map.of("type", "array", "items", items);
  }

  /** An object schema from alternating property names and schemas, in declaration order. */
  private static Map<String, Object> object(Object... namesAndSchemas) {
    final var properties = new LinkedHashMap<String, Object>();
    if (namesAndSchemas.length % 2 != 0) {
      throw new IllegalArgumentException("Expected alternating property names and schemas");
    }
    for (int i = 0; i + 1 < namesAndSchemas.length; i += 2) {
      properties.put((String) namesAndSchemas[i], namesAndSchemas[i + 1]);
    }
    return Map.of("type", "object", "properties", properties);
  }

  private Resolution resolve(Map<String, Object> arguments, Map<String, Object> inputSchema) {
    return resolver.resolve(
        agentContext(), definition("tool", inputSchema), new ToolCall("call", "tool", arguments));
  }

  @Test
  void writesTheReferenceOfADocumentAsDataWithTheMapperOfTheRuntime() {
    // the mapper of the runtime reads documents and intrinsic functions in any object it converts
    final var runtimeMapper =
        new ObjectMapper()
            .registerModule(
                new JacksonModuleDocumentDeserializer(
                    mock(DocumentFactory.class), new DisabledIntrinsicFunctionExecutor()));
    final var withFunctionLikeProperty =
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE)
            .create(
                DocumentCreationRequest.from("data".getBytes(StandardCharsets.UTF_8))
                    .contentType("text/plain")
                    .fileName("data.txt")
                    .customProperties(
                        Map.of(
                            "transform",
                            Map.of("camunda.function.type", "base64", "params", List.of("x"))))
                    .build());
    final var agentDocument =
        AgentDocument.of(
            withFunctionLikeProperty, AgentDocumentOrigin.toolCall("search", "call-1"));

    final var definition =
        ToolDefinition.builder().name("tool").inputSchema(object("doc", DOC)).build();
    final var context =
        AgentContext.empty()
            .withFeatures(List.of(AgentFeatures.DOCUMENTS))
            .withDocuments(AgentDocuments.empty().register(List.of(agentDocument)))
            .withToolDefinitions(List.of(definition));

    final var result =
        new DocumentParameterResolver(runtimeMapper)
            .resolve(
                context,
                definition,
                new ToolCall("call", "tool", Map.of("doc", handle(agentDocument.id()))));

    assertThat(result)
        .isEqualTo(
            new Resolution.Resolved(Map.of("doc", TestDocuments.referenceJson(agentDocument))));
  }

  @Test
  void readsTheJsonOfAHandleTheModelSentAsDataWithTheMapperOfTheRuntime() {
    // the mapper of the runtime reads intrinsic functions in any object it converts
    final var runtimeMapper =
        new ObjectMapper()
            .registerModule(
                new JacksonModuleDocumentDeserializer(
                    mock(DocumentFactory.class), new DisabledIntrinsicFunctionExecutor()));
    final var agentDocument =
        AgentDocument.of(first, AgentDocumentOrigin.toolCall("search", "call-1"));
    final var definition =
        ToolDefinition.builder().name("tool").inputSchema(object("doc", DOC)).build();
    final var context =
        AgentContext.empty()
            .withFeatures(List.of(AgentFeatures.DOCUMENTS))
            .withDocuments(AgentDocuments.empty().register(List.of(agentDocument)))
            .withToolDefinitions(List.of(definition));
    final var handleJson =
        ("{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\","
                + "\"note\":{\"camunda.function.type\":\"base64\",\"params\":[\"x\"]}}")
            .formatted(agentDocument.id().value());

    final var result =
        new DocumentParameterResolver(runtimeMapper)
            .resolve(context, definition, new ToolCall("call", "tool", Map.of("doc", handleJson)));

    assertThat(result)
        .isEqualTo(
            new Resolution.Resolved(Map.of("doc", TestDocuments.referenceJson(agentDocument))));
  }
}
