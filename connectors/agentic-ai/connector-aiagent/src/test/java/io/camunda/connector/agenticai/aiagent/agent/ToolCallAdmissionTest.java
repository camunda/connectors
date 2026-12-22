/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import static io.camunda.connector.agenticai.aiagent.model.message.content.TextContent.textContent;
import static io.camunda.connector.agenticai.testutil.TestDocuments.createDocument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.message.AssistantMessage;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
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
import org.junit.jupiter.api.Test;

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

  private static final String UNKNOWN_DOC = rejection("doc", "doc_000000000000");

  private static final String BOGUS_DOC = mustBeHandle("doc");

  private static final String INVALID_JSON =
      "The arguments of this call were not a JSON object and were discarded.";

  private static final AgentContext WITHOUT_DOCUMENTS =
      AgentContext.empty().withFeatures(List.of(AgentFeatures.RUNTIME_TOOLS));

  private static final Document REPORT = createDocument("report data", "report.txt");
  private static final Map<String, Object> REPORT_HANDLE =
      Map.of("type", "camunda.agenticai.documentHandle", "id", AgentDocumentId.of(REPORT).value());

  private static final Map<String, Object> UNKNOWN_HANDLE =
      Map.of("type", "camunda.agenticai.documentHandle", "id", "doc_000000000000");

  private static final AgentContext KNOWING_REPORT =
      AgentContext.empty()
          .withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON)
          .withDocuments(
              AgentDocuments.empty()
                  .register(
                      List.of(
                          AgentDocument.of(
                              REPORT, AgentDocumentOrigin.userMessage(TestDocuments.MESSAGE_ID)))));

  private static final ToolDefinition TAG_TOOL = new ToolDefinition("tag", "Tag", tagSchema());

  private static final ToolDefinition BROKEN_SCHEMA_TOOL =
      new ToolDefinition(
          "check",
          "Check",
          Map.of(
              "type",
              "object",
              "properties",
              Map.of("code", Map.of("type", "string", "pattern", "(["))));

  private final ToolCallAdmission admission =
      new ToolCallAdmission(
          new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
          new GatewayToolHandlerRegistryImpl(),
          true);

  @Test
  void eachCallGetsTheKindOfTheOfferedToolOfItsName() {
    final var message =
        messageWith(
            new ToolCall("p1", "getWeather", Map.of("city", "Berlin")),
            new ToolCall("r1", "acme_note", Map.of("text", "x")));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(PROCESS_TOOL, RUNTIME_TOOL), message);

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

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(PROCESS_TOOL), message);

    assertThat(admitted.toolCalls())
        .containsExactly(
            new ToolCall("x1", "acme_unknown", Map.of())
                .withRejection("The tool 'acme_unknown' does not exist."),
            new ToolCall("p1", "getWeather", Map.of()));
  }

  @Test
  void aRejectedCallOfAToolWithOnlyOptionalParametersStaysRejectedAndGetsTheKindOfTheTool() {
    final var optionalOnlyTool =
        ToolDefinition.runtime(
            "acme_note",
            "Note",
            Map.of("type", "object", "properties", Map.of("text", Map.of("type", "string"))));
    final var call = new ToolCall("r1", "acme_note", Map.of()).withRejection(INVALID_JSON);

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(optionalOnlyTool), messageWith(call));

    assertThat(admitted.toolCalls())
        .singleElement()
        .satisfies(admittedCall -> {
          assertThat(admittedCall).isEqualTo(call.withKind(ToolKind.RUNTIME));
          assertThat(admittedCall.resultSource()).isEqualTo(ToolCall.ResultSource.REJECTED);
        });
  }

  @Test
  void aRejectedCallGetsNoSchemaCheck() {
    final var call = new ToolCall("r1", "tag", Map.of()).withRejection(INVALID_JSON);

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aRejectedCallOfAToolWithASchemaThatDoesNotCompileIsNotCompiled() {
    final var call = new ToolCall("r1", "check", Map.of()).withRejection(INVALID_JSON);

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(BROKEN_SCHEMA_TOOL), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aRejectedCallGetsNoDocumentParameterCheck() {
    final var call =
        new ToolCall("p1", "upload", Map.of("doc", "bogus")).withRejection(INVALID_JSON);

    final var admitted =
        admission.admit(KNOWING_REPORT, List.of(PROCESS_UPLOAD_TOOL), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aRejectedCallOfAToolThatIsNotOfferedIsRejectedForTheMissingTool() {
    final var call = new ToolCall("x1", "acme_unknown", Map.of()).withRejection(INVALID_JSON);

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(PROCESS_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(call.withRejection("The tool 'acme_unknown' does not exist."));
  }

  @Test
  void aMessageWithoutCallsIsReturnedAsItIs() {
    final var message = AssistantMessage.builder().content(List.of(textContent("Hi"))).build();

    assertThat(admission.admit(WITHOUT_DOCUMENTS, List.of(PROCESS_TOOL), message))
        .isSameAs(message);
  }

  @Test
  void aProcessCallWithAnInvalidDocumentParameterIsRejectedAndKeepsItsKind() {
    final var call = new ToolCall("p1", "upload", Map.of("doc", "bogus"));

    final var admitted =
        admission.admit(KNOWING_REPORT, List.of(PROCESS_UPLOAD_TOOL), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call.withRejection(BOGUS_DOC));
  }

  @Test
  void aCallOfEitherKindWithADocumentParameterIsRejectedWhenTheAgentKnowsNoDocuments() {
    final var knowingNothing =
        AgentContext.empty().withFeatures(TestAgentFeatures.DOCUMENT_REFERENCES_ON);
    final var processCall = new ToolCall("p1", "upload", Map.of("doc", REPORT_HANDLE));
    final var runtimeCall = new ToolCall("r1", "acme_upload", Map.of("doc", "bogus"));
    final var noDocuments =
        "Parameter 'doc' takes a document, but no document is known yet. Pass a handle after a tool"
            + " result or the user message gave you one.";

    final var admitted =
        admission.admit(
            knowingNothing,
            List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL),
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
        admission.admit(KNOWING_REPORT, List.of(RUNTIME_UPLOAD_TOOL), messageWith(call));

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
            List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL),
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
            List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL),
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
            List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL, PROCESS_TOOL),
            messageWith(invalidProcessCall, validRuntimeCall, invalidRuntimeCall, otherCall));

    assertThat(admitted.toolCalls())
        .containsExactly(
            invalidProcessCall.withRejection(BOGUS_DOC),
            validRuntimeCall.withKind(ToolKind.RUNTIME),
            invalidRuntimeCall.withKind(ToolKind.RUNTIME).withRejection(BOGUS_DOC),
            otherCall);
  }

  @Test
  void doesNotCheckTheArgumentsOfAToolWithoutDocumentParameters() {
    final var processCall = new ToolCall("p1", "getWeather", Map.of("doc", "bogus"));
    final var runtimeCall = new ToolCall("r1", "acme_note", Map.of("doc", "bogus"));

    final var admitted =
        admission.admit(
            KNOWING_REPORT,
            List.of(PROCESS_TOOL, RUNTIME_TOOL),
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
            List.of(PROCESS_UPLOAD_TOOL, RUNTIME_UPLOAD_TOOL),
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
        admission.admit(KNOWING_REPORT, List.of(PROCESS_ATTACH_TOOL), messageWith(call, list));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(rejection("message.file", "doc_000000000000")),
            list.withRejection(rejection("files[1]", "doc_000000000000")));
  }

  @Test
  void aCallWithAStringForAnArrayParameterIsRejectedWithThePathAndTheExpectedType() {
    final var call = new ToolCall("p1", "tag", Map.of("tags", "a, b", "level", 1));

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(schemaRejection("tag", "tags: string found, array expected")));
  }

  @Test
  void aCallIsRejectedForEachRuleOfTheSchemaThatItBreaks() {
    final var call =
        new ToolCall(
            "p1", "tag", Map.of("tags", List.of("a"), "level", 0, "color", "pink", "code", "abc"));

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(
                schemaRejection(
                    "tag",
                    "level: must have a minimum value of 1; color: does not have a value in the"
                        + " enumeration [\"red\", \"green\"]; code: does not match the regex pattern"
                        + " ^[A-Z]{3}$")));
  }

  @Test
  void aCallWithAnIntegerAsAWholeDecimalNumberIsAdmitted() {
    final var whole = new ToolCall("p1", "tag", Map.of("tags", List.of("a"), "level", 5.0d));
    final var fraction = new ToolCall("p2", "tag", Map.of("tags", List.of("a"), "level", 5.5d));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(whole, fraction));

    assertThat(admitted.toolCalls())
        .containsExactly(
            whole,
            fraction.withRejection(
                schemaRejection("tag", "level: number found, [integer, null] expected")));
  }

  @Test
  void aCallWithNullForOptionalParametersIsAdmittedWithItsArgumentsUnchanged() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", List.of("a"));
    arguments.put("level", 1);
    arguments.put("color", null);
    final var item = new HashMap<String, Object>();
    item.put("name", "x");
    item.put("weight", null);
    arguments.put("items", List.of(item));
    final var call = new ToolCall("p1", "tag", arguments);

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aCallWithNullForARequiredNullableParameterIsAdmitted() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", List.of("a"));
    arguments.put("level", null);
    final var call = new ToolCall("p1", "tag", arguments);

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  @Test
  void aValidNullForARequiredNullableParameterAddsNoProblemToAnotherProblemOfTheCall() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", "a, b");
    arguments.put("level", null);
    final var call = new ToolCall("p1", "tag", arguments);

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(schemaRejection("tag", "tags: string found, array expected")));
  }

  @Test
  void aNullForAnOptionalParameterAddsNoProblemToAnotherProblemOfTheCall() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", "a, b");
    arguments.put("level", 1);
    arguments.put("color", null);
    final var call = new ToolCall("p1", "tag", arguments);

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(schemaRejection("tag", "tags: string found, array expected")));
  }

  @Test
  void aCallWithNullForARequiredParameterThatIsNotNullableIsRejected() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("tags", null);
    arguments.put("level", 1);
    final var call = new ToolCall("p1", "tag", arguments);

    final var admitted = admission.admit(WITHOUT_DOCUMENTS, List.of(TAG_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(schemaRejection("tag", "required property 'tags' not found")));
  }

  @Test
  void aCallOfAGatewayToolIsCheckedAgainstItsInputSchema() {
    final var gatewayTool = new ToolDefinition("MCP_mcpClient___search", "Search", tagSchema());
    final var call = new ToolCall("g1", "MCP_mcpClient___search", Map.of("tags", "a, b"));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(gatewayTool), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(
                schemaRejection(
                    "MCP_mcpClient___search",
                    "tags: string found, array expected; required property 'level' not found")));
  }

  @Test
  void aCallOfARuntimeToolIsCheckedAgainstItsInputSchemaAndKeepsItsKind() {
    final var runtimeTool = ToolDefinition.runtime("acme_tag", "Tag", tagSchema());
    final var call = new ToolCall("r1", "acme_tag", Map.of("tags", "a", "level", 1));

    final var admitted =
        admission.admit(WITHOUT_DOCUMENTS, List.of(runtimeTool), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withKind(ToolKind.RUNTIME)
                .withRejection(schemaRejection("acme_tag", "tags: string found, array expected")));
  }

  @Test
  void aToolWhoseSchemaRefersToItselfWithoutEndFailsTheAdmissionWithTheSchemaErrorCode() {
    final var tool = new ToolDefinition("loop", "Loop", Map.of("type", "object", "$ref", "#"));
    final var call = new ToolCall("p1", "loop", Map.of("a", 1));

    assertThatThrownBy(() -> admission.admit(WITHOUT_DOCUMENTS, List.of(tool), messageWith(call)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo("TOOL_INPUT_SCHEMA_INVALID");
              assertThat(e.getMessage())
                  .startsWith(
                      "The input schema of the tool 'loop' does not compile: the check does not finish,"
                          + " such as for a schema that refers to itself without end. To turn the check"
                          + " of tool call arguments off, set"
                          + " camunda.connector.agenticai.aiagent.tool-argument-validation.enabled=false.");
            });
  }

  @Test
  void aToolWhoseSchemaDoesNotCompileFailsTheAdmissionOnlyWhenItIsCalled() {
    final var otherCall = new ToolCall("p1", "getWeather", Map.of("city", "Berlin"));
    final var brokenCall = new ToolCall("p2", "check", Map.of("code", "x"));

    assertThat(
            admission
                .admit(
                    WITHOUT_DOCUMENTS,
                    List.of(PROCESS_TOOL, BROKEN_SCHEMA_TOOL),
                    messageWith(otherCall))
                .toolCalls())
        .containsExactly(otherCall);
    assertThatThrownBy(() ->
            admission.admit(
                WITHOUT_DOCUMENTS,
                List.of(PROCESS_TOOL, BROKEN_SCHEMA_TOOL),
                messageWith(otherCall, brokenCall)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo("TOOL_INPUT_SCHEMA_INVALID");
              assertThat(e.getMessage())
                  .startsWith("The input schema of the tool 'check' does not compile: ")
                  .contains("the pattern '([' is not valid: Unclosed character class")
                  .doesNotContain("PatternSyntaxException", "\n")
                  .doesNotContain("..")
                  .endsWith(
                      ". To turn the check of tool call arguments off, set"
                          + " camunda.connector.agenticai.aiagent.tool-argument-validation.enabled=false.");
            });
  }

  @Test
  void withoutTheArgumentCheckNoSchemaIsCompiledOrChecked() {
    final var unchecked =
        new ToolCallAdmission(
            new DocumentParameterResolver(TestObjectMapperSupplier.INSTANCE),
            new GatewayToolHandlerRegistryImpl(),
            false);
    final var wrongCall = new ToolCall("p1", "tag", Map.of("tags", "a, b"));
    final var brokenCall = new ToolCall("p2", "check", Map.of("code", 5));
    final var unknownCall = new ToolCall("x1", "acme_unknown", Map.of());
    final var invalidDocumentCall = new ToolCall("p3", "upload", Map.of("doc", "bogus"));

    final var admitted =
        unchecked.admit(
            KNOWING_REPORT,
            List.of(TAG_TOOL, BROKEN_SCHEMA_TOOL, PROCESS_UPLOAD_TOOL),
            messageWith(wrongCall, brokenCall, unknownCall, invalidDocumentCall));

    assertThat(admitted.toolCalls())
        .containsExactly(
            wrongCall,
            brokenCall,
            unknownCall.withRejection("The tool 'acme_unknown' does not exist."),
            invalidDocumentCall.withRejection(BOGUS_DOC));
  }

  @Test
  void aCallWithAHandleSentAsAJsonStringIsAdmitted() {
    final var handleAsString =
        "{\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"%s\"}"
            .formatted(AgentDocumentId.of(REPORT).value());
    final var call = new ToolCall("p1", "attach", Map.of("files", List.of(handleAsString)));
    final var nested =
        new ToolCall(
            "p2", "attach", Map.of("message", Map.of("file", handleAsString, "caption", "c")));

    final var admitted =
        admission.admit(KNOWING_REPORT, List.of(PROCESS_ATTACH_TOOL), messageWith(call, nested));

    assertThat(admitted.toolCalls()).containsExactly(call, nested);
  }

  @Test
  void aCallWithAWrongHandleGetsOnlyTheProblemOfTheDocumentParameter() {
    final var withoutId =
        new ToolCall(
            "p1", "upload", Map.of("doc", Map.of("type", "camunda.agenticai.documentHandle")));
    final var number = new ToolCall("p2", "upload", Map.of("doc", 5));

    final var admitted =
        admission.admit(
            KNOWING_REPORT, List.of(PROCESS_UPLOAD_TOOL), messageWith(withoutId, number));

    assertThat(admitted.toolCalls())
        .containsExactly(withoutId.withRejection(BOGUS_DOC), number.withRejection(BOGUS_DOC));
  }

  @Test
  void aCallWithoutARequiredDocumentParameterIsRejected() {
    final var missing = new ToolCall("p1", "upload", Map.of());
    final var arguments = new HashMap<String, Object>();
    arguments.put("doc", null);
    final var nullDocument = new ToolCall("p2", "upload", arguments);

    final var admitted =
        admission.admit(
            KNOWING_REPORT, List.of(PROCESS_UPLOAD_TOOL), messageWith(missing, nullDocument));

    assertThat(admitted.toolCalls())
        .containsExactly(
            missing.withRejection(schemaRejection("upload", "required property 'doc' not found")),
            nullDocument.withRejection(
                schemaRejection("upload", "required property 'doc' not found")));
  }

  @Test
  void aCallWithAWrongHandleAndAnotherSchemaProblemGetsBothProblems() {
    final var call =
        new ToolCall("p1", "attach", Map.of("message", Map.of("file", "bogus", "caption", 5)));

    final var admitted =
        admission.admit(KNOWING_REPORT, List.of(PROCESS_ATTACH_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(
                mustBeHandle("message.file")
                    + " "
                    + schemaRejection(
                        "attach", "message.caption: integer found, string expected")));
  }

  @Test
  void aNullForARequiredDocumentParameterIsRejected() {
    final var arguments = new HashMap<String, Object>();
    arguments.put("doc", null);
    final var call = new ToolCall("p1", "upload", arguments);

    final var admitted =
        admission.admit(KNOWING_REPORT, List.of(PROCESS_UPLOAD_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(schemaRejection("upload", "required property 'doc' not found")));
  }

  @Test
  void aNullInAnArrayOfDocumentsIsRejected() {
    final var files = new ArrayList<Object>();
    files.add(null);
    final var call = new ToolCall("p1", "attach", Map.of("files", files));

    final var admitted =
        admission.admit(KNOWING_REPORT, List.of(PROCESS_ATTACH_TOOL), messageWith(call));

    assertThat(admitted.toolCalls())
        .containsExactly(
            call.withRejection(
                mustBeHandle("files[0]")
                    + " "
                    + schemaRejection(
                        "attach",
                        "files[0]: must not be valid to the schema {\"type\":\"null\"}")));
  }

  @Test
  void aRefToTheSchemaOfADocumentParameterAcceptsAnyValueThatIsNotNull() {
    final var schema = new LinkedHashMap<String, Object>(documentSchema());
    schema.put(
        "properties",
        Map.of(
            "doc", AgentDocumentHandle.schema(null), "copy", Map.of("$ref", "#/properties/doc")));
    final var tool = new ToolDefinition("upload", "Upload", schema);
    final var call = new ToolCall("p1", "upload", Map.of("doc", REPORT_HANDLE, "copy", "bogus"));

    final var admitted = admission.admit(KNOWING_REPORT, List.of(tool), messageWith(call));

    assertThat(admitted.toolCalls()).containsExactly(call);
  }

  private static String schemaRejection(String tool, String problems) {
    return ("The arguments do not match the input schema of the tool '%s': %s. Call the tool again"
            + " with arguments that match its schema.")
        .formatted(tool, problems);
  }

  private static String mustBeHandle(String path) {
    return ("Parameter '%s' must be the handle of a document from the conversation: a JSON object"
            + " such as {\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_…\"}.")
        .formatted(path);
  }

  private static String rejection(String path, String id) {
    return ("Parameter '%s' has the id '%s', but the conversation has no document with this id."
            + " Pass the handle of a document from the conversation: a JSON object such as"
            + " {\"type\":\"camunda.agenticai.documentHandle\",\"id\":\"doc_…\"}.")
        .formatted(path, id);
  }

  /** A file with a caption in an object, and a list of documents. */
  private static Map<String, Object> attachSchema() {
    final var message =
        Map.of(
            "type",
            "object",
            "properties",
            Map.of("file", AgentDocumentHandle.schema(null), "caption", Map.of("type", "string")));
    final var files = Map.of("type", "array", "items", AgentDocumentHandle.schema(null));
    return Map.of("type", "object", "properties", Map.of("message", message, "files", files));
  }

  /**
   * The required array {@code tags}, the required nullable integer {@code level} with a minimum,
   * and optional parameters with an enum, a pattern and an array of objects.
   */
  private static Map<String, Object> tagSchema() {
    final var properties = new LinkedHashMap<String, Object>();
    properties.put("tags", Map.of("type", "array", "items", Map.of("type", "string")));
    properties.put("level", Map.of("type", List.of("integer", "null"), "minimum", 1));
    properties.put("color", Map.of("type", "string", "enum", List.of("red", "green")));
    properties.put("code", Map.of("type", "string", "pattern", "^[A-Z]{3}$"));
    properties.put(
        "items",
        Map.of(
            "type",
            "array",
            "items",
            Map.of(
                "type",
                "object",
                "properties",
                Map.of("name", Map.of("type", "string"), "weight", Map.of("type", "number")),
                "required",
                List.of("name"))));
    return Map.of("type", "object", "properties", properties, "required", List.of("tags", "level"));
  }

  private static Map<String, Object> documentSchema() {
    return Map.of(
        "type",
        "object",
        "properties",
        Map.of("doc", AgentDocumentHandle.schema("The file")),
        "required",
        List.of("doc"));
  }

  private static AssistantMessage messageWith(ToolCall... calls) {
    return AssistantMessage.builder()
        .content(List.of(textContent("calling tools")))
        .toolCalls(List.of(calls))
        .build();
  }
}
