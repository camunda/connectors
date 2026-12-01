/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.chatmodel.LogEventsTestSupport.logsOf;
import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.InvalidToolInputSchemaException;
import io.camunda.connector.agenticai.aiagent.api.tool.ToolArgumentsValidator;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall.InvalidJsonArguments;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.testutil.TestAgentFeatures;
import io.camunda.connector.agenticai.testutil.TestDocuments;
import io.camunda.connector.agenticai.testutil.TestObjectMapperSupplier;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.error.ConnectorException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ToolCallAdmissionTest {

  private static final ToolDefinition PROCESS_TOOL =
      new ToolDefinition("getWeather", "Weather", Map.of("type", "object"));
  private static final ToolDefinition RUNTIME_TOOL =
      ToolDefinition.runtime("acme_note", "Note", Map.of("type", "object"));

  private static final ToolDefinition PROCESS_UPLOAD_TOOL =
      new ToolDefinition("upload", "Upload", documentSchema());
  private static final ToolDefinition RUNTIME_UPLOAD_TOOL =
      ToolDefinition.runtime("acme_upload", "Upload", documentSchema());

  private static final ToolDefinition PROCESS_ATTACH_TOOL =
      new ToolDefinition("attach", "Attach", attachSchema());

  private static final ToolDefinition SEARCH_TOOL =
      new ToolDefinition("search", "Search", searchSchema());

  private static final ToolDefinition LOOKUP_TOOL =
      new ToolDefinition(
          "lookup",
          "Lookup",
          Map.of("type", "object", "properties", Map.of("q", Map.of("type", "string"))));

  private static final ToolDefinition INVITE_TOOL =
      new ToolDefinition(
          "invite",
          "Invite",
          Map.of(
              "type",
              "object",
              "properties",
              Map.of(
                  "people",
                  Map.of(
                      "type",
                      "array",
                      "items",
                      Map.of(
                          "type",
                          "object",
                          "properties",
                          Map.of(
                              "name", Map.of("type", "string"), "nick", Map.of("type", "string")),
                          "required",
                          List.of("name"))))));

  private static final ToolDefinition RENAME_TOOL =
      new ToolDefinition(
          "rename",
          "Rename",
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("nick", Map.of("type", List.of("string", "null"))),
              "required",
              List.of("nick")));

  private static final ToolDefinition RENAME_STRICT_TOOL =
      new ToolDefinition(
          "rename_strict",
          "Rename",
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("nick", Map.of("type", "string")),
              "required",
              List.of("nick")));

  private static final ToolDefinition BROKEN_PATTERN_TOOL =
      new ToolDefinition(
          "check",
          "Check",
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("code", Map.of("type", "string", "pattern", "(["))));

  private static final ToolDefinition MCP_ADD_TOOL =
      new ToolDefinition(
          "MCP_A_HTTP_MCP_Client___add",
          "Adds",
          Map.of("type", "object", "properties", Map.of("a", Map.of("type", "integer"))));

  private static final String UNKNOWN_DOC = rejection("doc", "doc_000000000000");

  private static final String BOGUS_DOC = mustBeHandle("doc");

  private static final AgentContext WITHOUT_DOCUMENTS =
      AgentContext.empty().withFeatures(List.of(AgentFeatures.RUNTIME_TOOLS));

  private static final Document REPORT = createDocument("report data", "report.txt");
  private static final Map<String, Object> REPORT_HANDLE =
      Map.of("type", "camunda.agenticai.document", "id", AgentDocumentId.of(REPORT).value());
  private static final String REPORT_HANDLE_JSON =
      "{\"type\":\"camunda.agenticai.document\",\"id\":\"%s\"}"
          .formatted(AgentDocumentId.of(REPORT).value());

  private static final Map<String, Object> UNKNOWN_HANDLE =
      Map.of("type", "camunda.agenticai.document", "id", "doc_000000000000");

  private static final AgentContext KNOWING_REPORT =
      AgentContext.empty()
          .withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .withDocuments(
              AgentDocuments.empty()
                  .register(
                      List.of(
                          AgentDocument.of(
                              REPORT, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))));

  private final ToolCallAdmission admission =
      new ToolCallAdmission(
          new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
          mock(GatewayToolHandlerRegistry.class),
          true);

  @Test
  void eachCallGetsTheKindOfTheOfferedToolOfItsName() {
    final var message =
        messageWith(
            new ToolCall("p1", "getWeather", Map.of("city", "Berlin")),
            new ToolCall("r1", "acme_note", Map.of("text", "x")));

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(PROCESS_TOOL, RUNTIME_TOOL)), message);

    assertThat(admitted)
        .isEqualTo(
            message.withToolCalls(
                List.of(
                    new ToolCall("p1", "getWeather", Map.of("city", "Berlin")),
                    new ToolCall("r1", "acme_note", Map.of("text", "x"))
                        .withKind(ToolKind.RUNTIME))));
  }

  @Test
  void aCallOfAToolThatIsNotOfferedIsRejected() {
    final var message =
        messageWith(
            new ToolCall("x1", "acme_unknown", Map.of()),
            new ToolCall("p1", "getWeather", Map.of()));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(PROCESS_TOOL)), message);

    assertThat(admitted.toolCalls())
        .containsExactly(
            new ToolCall("x1", "acme_unknown", Map.of())
                .withRejection("The tool 'acme_unknown' does not exist."),
            new ToolCall("p1", "getWeather", Map.of()));
  }

  @Test
  void aMessageWithoutCallsIsReturnedAsItIs() {
    final var message = AssistantMessage.builder().content(List.of(textContent("Hi"))).build();

    assertThat(
            admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(PROCESS_TOOL)), message))
        .isSameAs(message);
  }

  @Test
  void aProcessCallWithAnInvalidDocumentParameterIsRejectedAndKeepsItsKind() {
    final var call = new ToolCall("p1", "upload", Map.of("doc", "bogus"));

    final var admitted =
        admission.admit(
            KNOWING_REPORT, admission.compile(List.of(PROCESS_UPLOAD_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call.withRejection(BOGUS_DOC));
  }

  @Test
  void aCallOfEitherKindWithADocumentParameterIsRejectedWhenTheAgentKnowsNoDocuments() {
    final var knowingNothing =
        AgentContext.empty().withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
    final var processCall = new ToolCall("p1", "upload", Map.of("doc", REPORT_HANDLE));
    final var runtimeCall = new ToolCall("r1", "acme_upload", Map.of("doc", "bogus"));
    final var noDocuments =
        "Parameter 'doc' takes a document, but the conversation has no documents. Do not pass a"
            + " document.";

    final var admitted =
        admission.admit(
            knowingNothing,
            admission.compile(List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL)),
            messageWith(processCall, runtimeCall));

    assertThat(admitted.toolCalls())
        .containsExactly(
            processCall.withRejection(noDocuments),
            runtimeCall.withKind(ToolKind.RUNTIME).withRejection(noDocuments));
  }

  @Test
  void aRuntimeCallWithAnInvalidDocumentParameterIsRejectedAndKeepsItsKind() {
    final var call = new ToolCall("r1", "acme_upload", Map.of("doc", "bogus"));

    final var admitted =
        admission.admit(
            KNOWING_REPORT, admission.compile(List.of(RUNTIME_UPLOAD_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(call.withKind(ToolKind.RUNTIME).withRejection(BOGUS_DOC));
  }

  @Test
  void aCallOfEitherKindWithAHandleOfAKnownDocumentIsAdmittedWithItsArgumentsUnchanged() {
    final var processCall = new ToolCall("p1", "upload", Map.of("doc", REPORT_HANDLE));
    final var runtimeCall = new ToolCall("r1", "acme_upload", Map.of("doc", REPORT_HANDLE));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            admission.compile(List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL)),
            messageWith(processCall, runtimeCall));

    assertThat(admitted.toolCalls())
        .containsExactly(processCall, runtimeCall.withKind(ToolKind.RUNTIME));
  }

  @Test
  void aCallOfEitherKindWithTheBareIdOfADocumentIsRejected() {
    final var knownId = AgentDocumentId.of(REPORT).value();
    final var processKnown = new ToolCall("p1", "upload", Map.of("doc", knownId));
    final var runtimeKnown = new ToolCall("r1", "acme_upload", Map.of("doc", " " + knownId + "\n"));
    final var processUnknown = new ToolCall("p2", "upload", Map.of("doc", "doc_000000000000"));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            admission.compile(List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL)),
            messageWith(processKnown, runtimeKnown, processUnknown));

    assertThat(admitted.toolCalls())
        .containsExactly(
            processKnown.withRejection(BOGUS_DOC),
            runtimeKnown.withKind(ToolKind.RUNTIME).withRejection(BOGUS_DOC),
            processUnknown.withRejection(BOGUS_DOC));
  }

  @Test
  void rejectsOnlyTheCallsWithAnInvalidDocumentParameterOfABatch() {
    final var invalidProcessCall = new ToolCall("p1", "upload", Map.of("doc", "bogus"));
    final var validRuntimeCall = new ToolCall("r1", "acme_upload", Map.of("doc", REPORT_HANDLE));
    final var invalidRuntimeCall = new ToolCall("r2", "acme_upload", Map.of("doc", "bogus"));
    final var otherCall = new ToolCall("p2", "getWeather", Map.of("city", "Berlin"));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            admission.compile(List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL, PROCESS_TOOL)),
            messageWith(invalidProcessCall, validRuntimeCall, invalidRuntimeCall, otherCall));

    assertThat(admitted.toolCalls())
        .containsExactly(
            invalidProcessCall.withRejection(BOGUS_DOC),
            validRuntimeCall.withKind(ToolKind.RUNTIME),
            invalidRuntimeCall.withKind(ToolKind.RUNTIME).withRejection(BOGUS_DOC),
            otherCall);
  }

  @Test
  void doesNotCheckDocumentParametersWithoutTheDocumentsFeature() {
    final var processCall = new ToolCall("p1", "upload", Map.of("doc", UNKNOWN_HANDLE));
    final var runtimeCall = new ToolCall("r1", "acme_upload", Map.of("doc", UNKNOWN_HANDLE));

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS,
            admission.compile(List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL)),
            messageWith(processCall, runtimeCall));

    assertThat(admitted.toolCalls())
        .containsExactly(processCall, runtimeCall.withKind(ToolKind.RUNTIME));
  }

  @Test
  void doesNotCheckTheArgumentsOfAToolWithoutDocumentParameters() {
    final var processCall = new ToolCall("p1", "getWeather", Map.of("doc", "bogus"));
    final var runtimeCall = new ToolCall("r1", "acme_note", Map.of("doc", "bogus"));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            admission.compile(List.of(PROCESS_TOOL, RUNTIME_TOOL)),
            messageWith(processCall, runtimeCall));

    assertThat(admitted.toolCalls())
        .containsExactly(processCall, runtimeCall.withKind(ToolKind.RUNTIME));
  }

  @Test
  void aCallOfEitherKindWithAHandleOfAnUnknownDocumentIsRejectedAndKeepsItsKind() {
    final var processCall = new ToolCall("p1", "upload", Map.of("doc", UNKNOWN_HANDLE));
    final var runtimeCall = new ToolCall("r1", "acme_upload", Map.of("doc", UNKNOWN_HANDLE));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            admission.compile(List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL)),
            messageWith(processCall, runtimeCall));

    assertThat(admitted.toolCalls())
        .containsExactly(
            processCall.withRejection(UNKNOWN_DOC),
            runtimeCall.withKind(ToolKind.RUNTIME).withRejection(UNKNOWN_DOC));
  }

  @Test
  void aCallWithAnUnknownHandleNestedInAnObjectOrAnArrayIsRejectedWithTheFullPath() {
    final var call =
        new ToolCall(
            "p1", "attach", Map.of("message", Map.of("file", UNKNOWN_HANDLE, "caption", "c")));
    final var list =
        new ToolCall("p2", "attach", Map.of("files", List.of(REPORT_HANDLE, UNKNOWN_HANDLE)));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            admission.compile(List.of(PROCESS_ATTACH_TOOL)),
            messageWith(call, list));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(rejection("message.file", "doc_000000000000")),
            list.withRejection(rejection("files[1]", "doc_000000000000")));
  }

  @Test
  void aCallWithAStringForAnArrayParameterIsRejectedWithThePathAndTheExpectedType() {
    final var call = new ToolCall("p1", "search", Map.of("tags", "a, b"));

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(SEARCH_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(
                "The arguments do not match the input schema of the tool 'search': tags: expected"
                    + " array, got string. Call the tool again with arguments that match its"
                    + " schema."));
  }

  @Test
  void anIntegerSentAsAZeroFractionNumberIsAdmittedWithItsArgumentsUnchanged() {
    final var call = new ToolCall("p1", "search", Map.of("tags", List.of("a"), "count", 5.0));

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(SEARCH_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
    assertThat(admitted.toolCalls().getFirst().arguments().get("count")).isEqualTo(5.0);
  }

  @Test
  void aDocumentHandleSentAsAJsonStringPassesTheSchemaCheck() {
    final var call = new ToolCall("p1", "upload", Map.of("doc", REPORT_HANDLE_JSON));

    final var admitted =
        admission.admit(
            KNOWING_REPORT, admission.compile(List.of(PROCESS_UPLOAD_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aNullForAnOptionalParameterPassesTheSchemaCheck() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", List.of("a"));
    arguments.put("note", null);
    final var call = new ToolCall("p1", "search", arguments);

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(SEARCH_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aNullForAnOptionalParameterInsideAnArrayItemPassesTheSchemaCheck() {
    final var person = new HashMap<String, Object>();
    person.put("name", "Ada");
    person.put("nick", null);
    final var call = new ToolCall("p1", "invite", Map.of("people", List.of(person)));

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(INVITE_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aNullForARequiredNullableParameterPassesTheSchemaCheck() {
    final var nullable = new HashMap<String, Object>();
    nullable.put("nick", null);
    final var nullableCall = new ToolCall("p1", "rename", nullable);
    final var notNullableCall = new ToolCall("p2", "rename_strict", nullable);

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS,
            admission.compile(List.of(RENAME_TOOL, RENAME_STRICT_TOOL)),
            messageWith(nullableCall, notNullableCall));

    assertThat(admitted.toolCalls())
        .containsExactly(
            nullableCall,
            notNullableCall.withRejection(
                "The arguments do not match the input schema of the tool 'rename_strict': nick:"
                    + " expected string, got null. Call the tool again with arguments that match"
                    + " its schema."));
  }

  @Test
  void aNullForARequiredNullableParameterBehindARefWithAPlusSignPassesTheSchemaCheck() {
    final var tool =
        new ToolDefinition(
            "nested",
            "Nested",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("$ref", "#/$defs/a+b")),
                "$defs",
                Map.of("a+b", RENAME_TOOL.inputSchema())));
    final var call = new ToolCall("p1", "nested", Map.of("p", withNull("nick")));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("optionalNullSchemas")
  void aNullForAnOptionalParameterBehindRefAnyOfOrAllOfPassesTheSchemaCheck(
      String name, Map<String, Object> schema, Map<String, Object> arguments) {
    final var tool = new ToolDefinition("nested", "Nested", schema);
    final var call = new ToolCall("p1", "nested", arguments);

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  static Stream<Arguments> optionalNullSchemas() {
    final var nick = Map.of("nick", Map.of("type", "string"));
    final var object = Map.of("type", "object", "properties", nick);
    return Stream.of(
        Arguments.of(
            "$ref",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("$ref", "#/$defs/person")),
                "$defs",
                Map.of("person", object)),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "anyOf",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("anyOf", List.of(object, Map.of("type", "string"))))),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "allOf",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("allOf", List.of(object, Map.of("type", "object"))))),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "a ref with the $id of the schema",
            Map.of(
                "$id",
                "https://example.com/tool",
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("$ref", "https://example.com/tool#/$defs/person")),
                "$defs",
                Map.of("person", object)),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "$ref to the root",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("nick", Map.of("type", "string"), "child", Map.of("$ref", "#"))),
            Map.of("child", withNull("nick"))),
        Arguments.of(
            "an anyOf where one branch keeps the parameter optional",
            Map.of(
                "type",
                "object",
                "properties",
                nick,
                "anyOf",
                List.of(Map.of("required", List.of("nick")), Map.of())),
            withNull("nick")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("requiredNullableSchemas")
  void aNullForARequiredNullableParameterReachedThroughAKeywordPassesTheSchemaCheck(
      String name, Map<String, Object> schema, Map<String, Object> arguments) {
    final var tool = new ToolDefinition("nested", "Nested", schema);
    final var call = new ToolCall("p1", "nested", arguments);

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  static Stream<Arguments> requiredNullableSchemas() {
    final var nullable = RENAME_TOOL.inputSchema();
    final var requiresNick = Map.of("required", List.of("nick"));
    final var nick = Map.of("nick", Map.of("type", List.of("string", "null")));
    return Stream.of(
        Arguments.of(
            "oneOf",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of(
                    "p",
                    Map.of(
                        "properties",
                        nick,
                        "oneOf",
                        List.of(requiresNick, Map.of("required", List.of("nick", "other")))))),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "oneOf with a branch of another type",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("oneOf", List.of(nullable, Map.of("type", "string"))))),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "if, then and else",
            Map.of(
                "type",
                "object",
                "properties",
                nick,
                "if",
                Map.of("properties", Map.of("kind", Map.of("const", "a"))),
                "then",
                requiresNick,
                "else",
                requiresNick),
            withNull("nick")),
        Arguments.of(
            "a local $anchor ref",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("$ref", "#person")),
                "$defs",
                Map.of(
                    "person",
                    Map.of(
                        "$anchor",
                        "person",
                        "type",
                        "object",
                        "properties",
                        nick,
                        "required",
                        List.of("nick")))),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "a ref with the $id of the schema",
            Map.of(
                "$id",
                "https://example.com/tool",
                "type",
                "object",
                "properties",
                Map.of("p", Map.of("$ref", "https://example.com/tool#/$defs/person")),
                "$defs",
                Map.of("person", nullable)),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "additionalProperties",
            Map.of("type", "object", "additionalProperties", nullable),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "patternProperties",
            Map.of("type", "object", "patternProperties", Map.of("^p", nullable)),
            Map.of("p1", withNull("nick"))),
        Arguments.of(
            "prefixItems",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("pair", Map.of("type", "array", "prefixItems", List.of(nullable)))),
            Map.of("pair", List.of(withNull("nick")))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("nullableRequiredByOneBranchSchemas")
  void aNullForARequiredNullableParameterOfOneBranchPassesTheSchemaCheck(
      String name, Map<String, Object> schema, Map<String, Object> arguments) {
    final var tool = new ToolDefinition("nested", "Nested", schema);
    final var call = new ToolCall("p1", "nested", arguments);

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  static Stream<Arguments> nullableRequiredByOneBranchSchemas() {
    final var nick = Map.of("nick", Map.of("type", List.of("string", "null")));
    final var kindIsA = Map.of("kind", Map.of("const", "a"));
    final var person = Map.of("type", "object", "properties", nick, "required", List.of("nick"));
    final var decoy = new LinkedHashMap<String, Object>();
    decoy.put("$anchor", "person");
    decoy.put("type", "object");
    decoy.put("properties", nick);
    final var realPerson = new LinkedHashMap<String, Object>(person);
    realPerson.put("$anchor", "person");
    final var anchorSchema = new LinkedHashMap<String, Object>();
    anchorSchema.put("type", "object");
    anchorSchema.put("properties", Map.of("p", Map.of("$ref", "#person")));
    anchorSchema.put("default", decoy);
    anchorSchema.put("$defs", Map.of("person", realPerson));
    final var arguments = new HashMap<String, Object>();
    arguments.put("kind", "a");
    arguments.put("nick", null);
    return Stream.of(
        Arguments.of(
            "a discriminated oneOf where only the matching branch requires it",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("kind", Map.of("type", "string"), "nick", nick.get("nick")),
                "oneOf",
                List.of(
                    Map.of(
                        "type",
                        "object",
                        "properties",
                        kindIsA,
                        "required",
                        List.of("kind", "nick")),
                    Map.of(
                        "type",
                        "object",
                        "properties",
                        Map.of("kind", Map.of("const", "b")),
                        "required",
                        List.of("kind")))),
            arguments),
        Arguments.of(
            "an if and then without else",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("kind", Map.of("type", "string"), "nick", nick.get("nick")),
                "if",
                Map.of("properties", kindIsA, "required", List.of("kind")),
                "then",
                Map.of("required", List.of("nick"))),
            arguments),
        Arguments.of(
            "an anyOf of a string enum ref and an object ref",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of(
                    "p",
                    Map.of(
                        "anyOf",
                        List.of(Map.of("$ref", "#/$defs/mode"), Map.of("$ref", "#/$defs/person")))),
                "$defs",
                Map.of(
                    "mode", Map.of("type", "string", "enum", List.of("x", "y")), "person", person)),
            Map.of("p", withNull("nick"))),
        Arguments.of(
            "a $anchor decoy under default before the real definition",
            anchorSchema,
            Map.of("p", withNull("nick"))));
  }

  @Test
  void whenBothCopiesFailTheRejectionShowsTheProblemsOfThePrunedCopy() {
    final var tool =
        new ToolDefinition(
            "nested",
            "Nested",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("name", Map.of("type", "string"), "nick", Map.of("type", "string")),
                "required",
                List.of("name")));
    final var call = new ToolCall("p1", "nested", withNull("nick"));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls().getFirst().rejection())
        .isEqualTo(
            "The arguments do not match the input schema of the tool 'nested': name: required"
                + " property 'name' not found. Call the tool again with arguments that match its"
                + " schema.");
  }

  @Test
  void aNullForAnOptionalParameterUnderAdditionalPropertiesPassesTheSchemaCheck() {
    final var tool =
        new ToolDefinition(
            "nested",
            "Nested",
            Map.of(
                "type",
                "object",
                "additionalProperties",
                Map.of("type", "object", "properties", Map.of("nick", Map.of("type", "string")))));
    final var call = new ToolCall("p1", "nested", Map.of("p", withNull("nick")));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  private static Map<String, Object> withNull(String name) {
    final var map = new HashMap<String, Object>();
    map.put(name, null);
    return map;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("wrongHandles")
  void aWrongHandleTypeGivesOneProblemAtTheDocumentPath(String name, Object value) {
    final var call = new ToolCall("p1", "upload", Map.of("doc", value));

    final var admitted =
        admission.admit(
            KNOWING_REPORT, admission.compile(List.of(PROCESS_UPLOAD_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call.withRejection(BOGUS_DOC));
  }

  static Stream<Arguments> wrongHandles() {
    return Stream.of(
        Arguments.of(
            "a handle with a wrong type",
            Map.of("type", "other", "id", AgentDocumentId.of(REPORT).value())),
        Arguments.of("a plain string", "report"),
        Arguments.of("a bare id", AgentDocumentId.of(REPORT).value()));
  }

  @Test
  void aProblemAtAPathThatOnlyStartsWithADocumentPathIsKept() {
    final var properties = new LinkedHashMap<String, Object>();
    properties.put("report", DocumentParameter.documentSchema(null));
    properties.put("reports", Map.of("type", "integer"));
    properties.put(
        "files",
        Map.of(
            "type", "array", "items", withMaxProperties(DocumentParameter.documentSchema(null))));
    final var tool =
        new ToolDefinition("files", "Files", Map.of("type", "object", "properties", properties));
    final var third = new LinkedHashMap<String, Object>(REPORT_HANDLE);
    third.put("name", "report.txt");
    final var files = new ArrayList<Object>();
    files.add(REPORT_HANDLE);
    files.add("bogus");
    for (int i = 2; i < 10; i++) {
      files.add(REPORT_HANDLE);
    }
    files.add(third);
    final var call =
        new ToolCall("p1", "files", Map.of("report", "bogus", "reports", "many", "files", files));

    final var admitted =
        admission.admit(KNOWING_REPORT, admission.compile(List.of(tool)), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(
                "The arguments do not match the input schema of the tool 'files': reports: expected"
                    + " integer, got string; files[10]: must have at most 2 properties."
                    + " Call the tool again with arguments that match its schema. "
                    + mustBeHandle("report")
                    + " "
                    + mustBeHandle("files[1]")));
  }

  private static Map<String, Object> withMaxProperties(Map<String, Object> schema) {
    final var result = new LinkedHashMap<String, Object>(schema);
    result.put("maxProperties", 2);
    return result;
  }

  private static String brokenToolText(String name) {
    return "The tool '%s' cannot be used because its input schema is invalid. The tool did not run."
            .formatted(name)
        + " Do not call this tool again.";
  }

  static Stream<Arguments> toolsWithABrokenSchema() {
    final var brokenRuntimeTool =
        ToolDefinition.runtime("acme_check", "Check", BROKEN_PATTERN_TOOL.inputSchema());
    final var brokenGatewayHandler = mock(GatewayToolHandler.class);
    when(brokenGatewayHandler.argumentsValidator(MCP_ADD_TOOL))
        .thenThrow(
            new InvalidToolInputSchemaException("the schema refers to https://example.com/s.json"));
    return Stream.of(
        Arguments.of("process tool", BROKEN_PATTERN_TOOL, null),
        Arguments.of("runtime tool", brokenRuntimeTool, null),
        Arguments.of("gateway tool", MCP_ADD_TOOL, brokenGatewayHandler));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("toolsWithABrokenSchema")
  void aCallOfAToolWithABrokenSchemaIsRejected(
      String kind, ToolDefinition tool, GatewayToolHandler handler) {
    final var registry = mock(GatewayToolHandlerRegistry.class);
    if (handler != null) {
      when(registry.handlerForToolDefinition(tool.name())).thenReturn(Optional.of(handler));
    }
    final var resolver = mock(DocumentParameterResolver.class);
    final var strictAdmission = new ToolCallAdmission(resolver, registry, true);
    final var call = new ToolCall("c1", tool.name(), Map.of("code", "x"));

    final var compiled = strictAdmission.compile(List.of(PROCESS_TOOL, tool));
    final var admitted = strictAdmission.admit(WITHOUT_DOCUMENTS, compiled, messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(call.withKind(tool.kind()).withRejection(brokenToolText(tool.name())));
    verifyNoInteractions(resolver);
    if (handler != null) {
      verify(handler, times(1)).argumentsValidator(tool);
    }
  }

  @Test
  void aCallOfAToolWithABrokenSchemaAndInvalidJsonGetsTheBrokenSchemaText() {
    final var call = markedCall("check", "{\"code\": ");

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS,
            admission.compile(List.of(PROCESS_TOOL, BROKEN_PATTERN_TOOL)),
            messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call.withRejection(brokenToolText("check")));
  }

  @Test
  void aToolWithABrokenSchemaIsLeftOutOfTheModelRequestAndTheOthersKeepTheirOrder() {
    final var messages = List.<Message>of(messageWith(new ToolCall("p1", "getWeather", Map.of())));
    final var snapshot =
        new ConversationSnapshot(
            messages, List.of(PROCESS_TOOL, BROKEN_PATTERN_TOOL, RUNTIME_TOOL));

    final var narrowed =
        admission
            .compile(List.of(PROCESS_TOOL, BROKEN_PATTERN_TOOL, RUNTIME_TOOL))
            .withUsableTools(snapshot);

    assertThat(narrowed)
        .isEqualTo(new ConversationSnapshot(messages, List.of(PROCESS_TOOL, RUNTIME_TOOL)));
  }

  @Test
  void ofTwoToolsWithTheSameNameOnlyTheFirstCanReachTheModelRequest() {
    final var usable = new ToolDefinition("check", "Check", Map.of("type", "object"));
    final var usableFirst = List.of(usable, BROKEN_PATTERN_TOOL);
    final var brokenFirst = List.of(BROKEN_PATTERN_TOOL, usable);

    assertThat(admission.compile(usableFirst).usableDefinitions()).containsExactly(usable);
    assertThat(admission.compile(brokenFirst).usableDefinitions()).isEmpty();
  }

  @Test
  void compileLogsOneWarningForEachToolLeftOutOfTheRequest() {
    final var otherBrokenTool =
        new ToolDefinition("verify", "Verify", BROKEN_PATTERN_TOOL.inputSchema());

    final var events =
        logsOf(
            ToolCallAdmission.class,
            () ->
                admission.compile(
                    List.of(PROCESS_TOOL, BROKEN_PATTERN_TOOL, otherBrokenTool, RUNTIME_TOOL)));

    assertThat(events).hasSize(2);
    assertThat(events).allSatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
    assertThat(events.get(0).getFormattedMessage())
        .contains("'check'")
        .contains("Unclosed character class");
    assertThat(events.get(1).getFormattedMessage())
        .contains("'verify'")
        .contains("Unclosed character class");
  }

  @Test
  void ofTwoEqualDefinitionsOfOneNameOnlyOneReachesTheModelRequest() {
    final var compiled = admission.compile(List.of(PROCESS_TOOL, PROCESS_TOOL, RUNTIME_TOOL));

    assertThat(compiled.usableDefinitions()).containsExactly(PROCESS_TOOL, RUNTIME_TOOL);
  }

  @Test
  void aBrokenDuplicateOfAUsableNameIsNeitherCompiledNorLogged() {
    final var usable = new ToolDefinition("check", "Check", Map.of("type", "object"));

    final var events =
        logsOf(
            ToolCallAdmission.class, () -> admission.compile(List.of(usable, BROKEN_PATTERN_TOOL)));

    assertThat(events).isEmpty();
  }

  @Test
  void withTheArgumentCheckOffOfTwoDifferentDefinitionsOfOneNameOnlyTheFirstIsOffered() {
    final var off =
        new ToolCallAdmission(
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
            mock(GatewayToolHandlerRegistry.class),
            false);
    final var first = new ToolDefinition("check", "First", Map.of("type", "object"));

    final var compiled = off.compile(List.of(first, BROKEN_PATTERN_TOOL));

    assertThat(compiled.usableDefinitions()).containsExactly(first);
  }

  @Test
  void withTheArgumentCheckOffABadCallIsAdmittedAndABrokenToolStaysInTheRequest() {
    final var off =
        new ToolCallAdmission(
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
            mock(GatewayToolHandlerRegistry.class),
            false);
    final var call = new ToolCall("p1", "search", Map.of("tags", "a, b"));

    final var compiled = off.compile(List.of(SEARCH_TOOL, BROKEN_PATTERN_TOOL));
    final var admitted = off.admit(WITHOUT_DOCUMENTS, compiled, messageWith(call));
    final var brokenCall = new ToolCall("p2", "check", Map.of("code", "x"));
    final var snapshot =
        new ConversationSnapshot(List.of(), List.of(SEARCH_TOOL, BROKEN_PATTERN_TOOL));

    assertThat(admitted.toolCalls()).containsExactly(call);
    assertThat(off.admit(WITHOUT_DOCUMENTS, compiled, messageWith(brokenCall)).toolCalls())
        .containsExactly(brokenCall);
    assertThat(compiled.withUsableTools(snapshot)).isEqualTo(snapshot);
  }

  private static ToolCall markedCall(String tool, String text) {
    return new ToolCall("c1", tool, Map.of())
        .withUnparsedArguments("openai", new InvalidJsonArguments(text, "the parser reason"));
  }

  private static String invalidJsonText(String excerpt) {
    return "The arguments of this call were not valid JSON and were discarded. The tool did not"
        + " run. You sent: "
        + excerpt
        + " (parser: the parser reason). Call the tool again with the complete JSON object of its"
        + " arguments.";
  }

  @Test
  void aCallWithInvalidJsonToAToolWithOnlyOptionalParametersIsRejected() {
    final var resolver = mock(DocumentParameterResolver.class);
    final var strictAdmission =
        new ToolCallAdmission(resolver, mock(GatewayToolHandlerRegistry.class), true);
    final var process =
        new ToolCall("p1", "lookup", Map.of())
            .withUnparsedArguments(
                "openai",
                new InvalidJsonArguments(
                    "{\"q\": \"a", "the JSON ends before it is complete at line 1, column 9"));
    final var runtime = markedCall("acme_note", "{");

    final var admitted =
        strictAdmission.admit(
            KNOWING_REPORT,
            strictAdmission.compile(List.of(LOOKUP_TOOL, RUNTIME_TOOL)),
            messageWith(process, runtime));

    assertThat(admitted.toolCalls())
        .containsExactly(
            process.withRejection(
                "The arguments of this call were not valid JSON and were discarded. The tool did"
                    + " not run. You sent: {\"q\": \"a (parser: the JSON ends before it is complete"
                    + " at line 1, column 9). Call the tool again with the complete JSON object of"
                    + " its arguments."),
            runtime.withKind(ToolKind.RUNTIME).withRejection(invalidJsonText("{")));
    verifyNoInteractions(resolver);
  }

  @Test
  void aCallWithInvalidJsonToAToolWithRequiredParametersGetsOnlyTheInvalidJsonText() {
    final var call = markedCall("search", "{\"tags\": [\"a\"");

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(SEARCH_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(call.withRejection(invalidJsonText("{\"tags\": [\"a\"")));
  }

  static Stream<Arguments> longInvalidJson() {
    final var ascii = "a".repeat(500);
    final var splitPair = "a".repeat(199) + "\uD83D\uDE00" + "b";
    return Stream.of(
        Arguments.of(ascii, "a".repeat(200)), Arguments.of(splitPair, "a".repeat(199)));
  }

  @ParameterizedTest
  @MethodSource("longInvalidJson")
  void anInvalidJsonRejectionQuotesOnlyTheFirst200Characters(String text, String excerpt) {
    final var call = markedCall("search", text);

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(SEARCH_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call.withRejection(invalidJsonText(excerpt)));
  }

  @Test
  void withTheArgumentCheckOffACallWithInvalidJsonIsStillRejected() {
    final var off =
        new ToolCallAdmission(
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
            mock(GatewayToolHandlerRegistry.class),
            false);
    final var call = markedCall("search", "{");

    final var admitted =
        off.admit(WITHOUT_DOCUMENTS, off.compile(List.of(SEARCH_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call.withRejection(invalidJsonText("{")));
  }

  @Test
  void aCallOfAnUnknownToolWithInvalidJsonGetsTheUnknownToolText() {
    final var call = markedCall("acme_unknown", "{");

    final var admitted =
        admission.admit(
            WITHOUT_DOCUMENTS, admission.compile(List.of(PROCESS_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(call.withRejection("The tool 'acme_unknown' does not exist."));
  }

  private static ToolCallAdmission gatewayAdmission(
      GatewayToolHandler handler, boolean argumentCheckEnabled) {
    final var registry = mock(GatewayToolHandlerRegistry.class);
    when(registry.handlerForToolDefinition(MCP_ADD_TOOL.name())).thenReturn(Optional.of(handler));
    return new ToolCallAdmission(
        new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
        registry,
        argumentCheckEnabled);
  }

  @Test
  void aGatewayToolCallIsCheckedByItsHandler() {
    final var handler = mock(GatewayToolHandler.class);
    when(handler.argumentsValidator(MCP_ADD_TOOL))
        .thenReturn(ToolArgumentsValidator.forSchema(MCP_ADD_TOOL.inputSchema()));
    final var gatewayAdmission = gatewayAdmission(handler, true);
    final var wrong = new ToolCall("g1", MCP_ADD_TOOL.name(), Map.of("a", "5"));
    final var right = new ToolCall("g2", MCP_ADD_TOOL.name(), Map.of("a", 5));

    final var admitted =
        gatewayAdmission.admit(
            WITHOUT_DOCUMENTS,
            gatewayAdmission.compile(List.of(MCP_ADD_TOOL)),
            messageWith(wrong, right));

    assertThat(admitted.toolCalls())
        .containsExactly(
            wrong.withRejection(
                "The arguments do not match the input schema of the tool"
                    + " 'MCP_A_HTTP_MCP_Client___add': a: expected integer, got string. Call the"
                    + " tool again with arguments that match its schema."),
            right);
  }

  @Test
  void aGatewayValidatorReceivesThePreparedCopy() {
    final var offered =
        new ToolDefinition(
            MCP_ADD_TOOL.name(),
            "Adds",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of(
                    "a",
                    Map.of("type", "integer"),
                    "doc",
                    DocumentParameter.documentSchema("The file"),
                    "note",
                    Map.of("type", "string"))));
    final var received = new ArrayList<Map<String, Object>>();
    final var handler = mock(GatewayToolHandler.class);
    when(handler.argumentsValidator(offered))
        .thenReturn(arguments -> {
          received.add(arguments);
          return new ToolArgumentsValidator.Result.Valid();
        });
    final var gatewayAdmission = gatewayAdmission(handler, true);
    final var arguments = new HashMap<String, Object>();
    arguments.put("a", 5);
    arguments.put("doc", REPORT_HANDLE_JSON);
    arguments.put("note", null);

    gatewayAdmission.admit(
        KNOWING_REPORT,
        gatewayAdmission.compile(List.of(offered)),
        messageWith(new ToolCall("g1", MCP_ADD_TOOL.name(), arguments)));

    assertThat(received).containsExactly(Map.of("a", 5, "doc", REPORT_HANDLE));
  }

  @Test
  void aGatewayValidatorReceivesTheDecodedHandleInBothCopies() {
    final var nick = Map.of("type", List.of("string", "null"));
    final var offered =
        new ToolDefinition(
            MCP_ADD_TOOL.name(),
            "Adds",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of(
                    "kind",
                    Map.of("type", "string"),
                    "nick",
                    nick,
                    "doc",
                    DocumentParameter.documentSchema("The file")),
                "oneOf",
                List.of(
                    Map.of(
                        "type",
                        "object",
                        "properties",
                        Map.of("kind", Map.of("const", "a")),
                        "required",
                        List.of("kind", "nick")),
                    Map.of(
                        "type",
                        "object",
                        "properties",
                        Map.of("kind", Map.of("const", "b")),
                        "required",
                        List.of("kind")))));
    final var received = new ArrayList<Map<String, Object>>();
    final var handler = mock(GatewayToolHandler.class);
    when(handler.argumentsValidator(offered))
        .thenReturn(arguments -> {
          received.add(arguments);
          return arguments.containsKey("nick")
              ? new ToolArgumentsValidator.Result.Valid()
              : new ToolArgumentsValidator.Result.Invalid(
                  List.of(new ToolArgumentsValidator.Problem("nick", "is required")));
        });
    final var gatewayAdmission = gatewayAdmission(handler, true);
    final var arguments = new HashMap<String, Object>();
    arguments.put("kind", "a");
    arguments.put("nick", null);
    arguments.put("doc", REPORT_HANDLE_JSON);
    final var call = new ToolCall("g1", MCP_ADD_TOOL.name(), arguments);

    final var admitted =
        gatewayAdmission.admit(
            KNOWING_REPORT, gatewayAdmission.compile(List.of(offered)), messageWith(call));

    final var withNull = new HashMap<String, Object>();
    withNull.put("kind", "a");
    withNull.put("nick", null);
    withNull.put("doc", REPORT_HANDLE);
    assertThat(admitted.toolCalls()).containsExactly(call);
    assertThat(received).containsExactly(Map.of("kind", "a", "doc", REPORT_HANDLE), withNull);
  }

  @Test
  void withTheArgumentCheckOffAdmissionDoesNotAskTheHandlerForAValidator() {
    final var handler = mock(GatewayToolHandler.class);
    final var gatewayAdmission = gatewayAdmission(handler, false);
    final var call = new ToolCall("g1", MCP_ADD_TOOL.name(), Map.of("a", "5"));

    final var admitted =
        gatewayAdmission.admit(
            WITHOUT_DOCUMENTS, gatewayAdmission.compile(List.of(MCP_ADD_TOOL)), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
    verifyNoInteractions(handler);
  }

  @ParameterizedTest
  @MethodSource("throwingGatewayHandlers")
  void aGatewayHandlerThatThrowsFailsTheJobWithToolInputSchemaInvalid(
      GatewayToolHandler handler, String message) {
    final var gatewayAdmission = gatewayAdmission(handler, true);
    final var assistantMessage =
        messageWith(new ToolCall("g1", MCP_ADD_TOOL.name(), Map.of("a", 5)));

    assertThatThrownBy(() ->
            gatewayAdmission.admit(
                WITHOUT_DOCUMENTS,
                gatewayAdmission.compile(List.of(MCP_ADD_TOOL)),
                assistantMessage))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo("TOOL_INPUT_SCHEMA_INVALID");
              assertThat(e.getMessage()).isEqualTo(message);
              assertThat(e).hasCauseInstanceOf(IllegalStateException.class);
            });
  }

  static Stream<Arguments> throwingGatewayHandlers() {
    final var failsToBuild = mock(GatewayToolHandler.class);
    when(failsToBuild.argumentsValidator(MCP_ADD_TOOL))
        .thenThrow(new IllegalStateException("boom"));
    final var failsToValidate = mock(GatewayToolHandler.class);
    when(failsToValidate.argumentsValidator(MCP_ADD_TOOL))
        .thenReturn(arguments -> {
          throw new IllegalStateException("boom");
        });
    return Stream.of(
        Arguments.of(
            failsToBuild,
            "Invalid tool 'MCP_A_HTTP_MCP_Client___add': its gateway could not build the validator"
                + " of the arguments (IllegalStateException)."),
        Arguments.of(
            failsToValidate,
            "Invalid tool 'MCP_A_HTTP_MCP_Client___add': its validator of the arguments failed"
                + " (IllegalStateException)."));
  }

  @Test
  void admittingAMessageAsksNoHandlerForAValidator() {
    final var handler = mock(GatewayToolHandler.class);
    when(handler.argumentsValidator(MCP_ADD_TOOL)).thenReturn(ToolArgumentsValidator.allowAll());
    final var gatewayAdmission = gatewayAdmission(handler, true);

    final var offered = gatewayAdmission.compile(List.of(MCP_ADD_TOOL));
    verify(handler, times(1)).argumentsValidator(MCP_ADD_TOOL);

    gatewayAdmission.admit(
        WITHOUT_DOCUMENTS,
        offered,
        messageWith(new ToolCall("g1", MCP_ADD_TOOL.name(), Map.of("a", 5))));

    verify(handler, times(1)).argumentsValidator(MCP_ADD_TOOL);
  }

  private static String mustBeHandle(String path) {
    return ("Parameter '%s' must be the handle of a document from the conversation: a JSON object"
            + " such as {\"type\":\"camunda.agenticai.document\",\"id\":\"doc_…\"}.")
        .formatted(path);
  }

  private static String rejection(String path, String id) {
    return ("Parameter '%s' has the id '%s', but the conversation has no document with this id."
            + " Pass the handle of a document from the conversation: a JSON object such as"
            + " {\"type\":\"camunda.agenticai.document\",\"id\":\"doc_…\"}.")
        .formatted(path, id);
  }

  /** A file with a caption in an object, and a list of documents. */
  private static Map<String, Object> attachSchema() {
    final var message =
        Map.of(
            "type",
            "object",
            "properties",
            Map.of(
                "file",
                DocumentParameter.documentSchema(null),
                "caption",
                Map.of("type", "string")));
    final var files = Map.of("type", "array", "items", DocumentParameter.documentSchema(null));
    return Map.of("type", "object", "properties", Map.of("message", message, "files", files));
  }

  private static Map<String, Object> documentSchema() {
    return Map.of(
        "type",
        "object",
        "properties",
        Map.of("doc", DocumentParameter.documentSchema("The file")));
  }

  private static Map<String, Object> searchSchema() {
    return Map.of(
        "type",
        "object",
        "properties",
        Map.of(
            "tags",
            Map.of("type", "array", "items", Map.of("type", "string")),
            "count",
            Map.of("type", "integer"),
            "note",
            Map.of("type", "string")),
        "required",
        List.of("tags"));
  }

  private static AssistantMessage messageWith(ToolCall... calls) {
    return AssistantMessage.builder()
        .content(List.of(textContent("calling tools")))
        .toolCalls(List.of(calls))
        .build();
  }
}
