/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.runtime.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.document.jackson.IntrinsicFunctionExecutor;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.TestDocumentFactory;
import io.camunda.connector.runtime.core.error.BpmnError;
import io.camunda.connector.runtime.core.error.ConnectorError;
import io.camunda.connector.runtime.core.outbound.ErrorExpressionJobContext;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class ConnectorResultHandlerTest {

  private final ObjectMapper objectMapper =
      ConnectorsObjectMapperSupplier.getCopy()
          .registerModule(new JacksonModuleDocumentSerializer());
  private final TestDocumentFactory documentFactory = new TestDocumentFactory();
  private final ConnectorResultHandler connectorResultHandler =
      new ConnectorResultHandler(objectMapper, documentFactory);

  @Test
  void binaryValueInResponseIsBase64AndExposesNoJavaObjectInResultExpression() {
    // A binary value (DynamoDB B attribute, AMQP header, Avro bytes, JDBC binary column) must not
    // reach FEEL as a Java object: from a raw object an expression can walk to a class loader.
    Object response = List.of(Map.of("bin", new byte[] {1, 2, 3}));

    var result =
        connectorResultHandler.createOutputVariables(
            response, null, "={b: response[1].bin, t: response[1].bin.class.name}", null);

    assertThat(result).containsEntry("b", "AQID");
    assertThat(result.get("t")).isNull();
  }

  @Test
  void binaryValueInResponseCannotReachAClassLoaderInResultExpression() {
    Object response = List.of(Map.of("bin", new byte[] {1, 2, 3}));
    String expression =
        "={n: {c: response[1].bin.class, l: c.module.layer, pl: l.findLoader(\"java.sql\"), "
            + "tc: pl.loadClass(\"java.lang.Thread\"), t: tc.newInstance, "
            + "cl: t.contextClassLoader, n: cl.toString}.n}";

    assertThrows(
        ConnectorInputException.class,
        () -> connectorResultHandler.createOutputVariables(response, null, expression, null));
  }

  @Test
  void createDocumentStillSerializesARealReferenceWhenTheCallerMapperOmitsTheSerializerModule() {
    // The constructor's own precondition — objectMapper must have JacksonModuleDocumentSerializer
    // registered — must be enforced internally, not merely documented: a caller mapper without it
    // would otherwise (since ConnectorsObjectMapperSupplier disables FAIL_ON_EMPTY_BEANS) silently
    // serialize the just-created Document as {}, uploading it and then losing the only reference.
    var bareMapper = ConnectorsObjectMapperSupplier.getCopy();
    var handler = new ConnectorResultHandler(bareMapper, documentFactory);

    var result =
        handler.createOutputVariables(
            Map.of(), null, "={myDoc: createDocument(\"aGVsbG8=\")}", null);

    @SuppressWarnings("unchecked")
    Map<String, Object> myDoc = (Map<String, Object>) result.get("myDoc");
    assertThat(myDoc).isNotEmpty();
  }

  @Test
  void feelEngineWrapperTest() {
    final var jsonDeserialized2 =
        Map.of(
            "data",
            List.of(
                Map.of("date", LocalDate.of(2024, 1, 1), "attr", "value1"),
                Map.of("date", LocalDate.of(2024, 2, 1), "attr", "value2")));

    final var actual =
        connectorResultHandler.createOutputVariables(
            jsonDeserialized2,
            null,
            """
            ={
            	res1: data[item.attr = "value1"][1].date,
            	res2: "hallo" + res1,
            	res3: 1 + 2,
            	res4: data[item.date = "2024-02-01"][1].attr,
            	res5: data[date(item.date) = date("2024-02-01")][1].attr,
            	res6: today()
            }
            """,
            null);

    assertThat(actual)
        .contains(
            Map.entry("res1", "2024-01-01"),
            Map.entry("res2", "hallo2024-01-01"),
            Map.entry("res3", 3),
            Map.entry("res4", "value2"),
            Map.entry("res5", "value2"),
            Map.entry("res6", LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)));
  }

  @Test
  void resultExpressionParseFailureNamesTheExpression() {
    // Regression test: an invalid FEEL expression previously surfaced as a bare
    // "Failed to evaluate expression '...'" incident with no indication of which header/property
    // was the culprit.
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () -> connectorResultHandler.createOutputVariables(Map.of(), null, "=", null));

    assertThat(exception).hasMessageContaining("Result expression could not be evaluated");
  }

  @Test
  void errorExpressionParseFailureNamesTheExpression() {
    final Map<String, String> jobHeaders = Map.of(Keywords.ERROR_EXPRESSION_KEYWORD, "=");
    final ErrorExpressionJobContext jobContext =
        new ErrorExpressionJobContext(new ErrorExpressionJobContext.ErrorExpressionJob(3));

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.examineErrorExpression(
                    Map.of(), jobHeaders, jobContext, null));

    assertThat(exception).hasMessageContaining("Error expression could not be evaluated");
  }

  @Test
  void ensureCanNotProduceIntrinsicFunction() {
    final String resultExpression =
        """
        {
          "camunda.function.type": myfun,
          "params": ["test"]
        }
        """;
    final Map<String, String> context = Map.of("myfun", "test");
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    context, null, resultExpression, null));

    assertThat(exception)
        .hasMessageContaining(
            "The connector result contains a forbidden literal 'camunda.function.type'");
  }

  @Test
  void resultVariableRejectsAForbiddenLiteralInTheResponseContent() {
    // SFD-069 route C: with resultVariable alone (no resultExpression), verifyNoForbiddenLiterals
    // previously never ran at all, so a webhook payload shaped like an intrinsic-function call
    // was written straight into a process variable, unchecked. This is the branch the finding's
    // remediation hint #3 asks to close.
    Object responseContent =
        Map.of(
            "probe",
            Map.of(
                "camunda.function.type",
                "createLink",
                "params",
                List.of(Map.of("camunda.document.type", "camunda"), "PT1H")));

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    responseContent, "hookResult", null, null));

    assertThat(exception)
        .hasMessageContaining(
            "The connector result contains a forbidden literal 'camunda.function.type'");
  }

  @Test
  void resultVariableAllowsOrdinaryResponseDataWithoutALiteral() {
    Object responseContent = Map.of("status", "ok", "count", 3);

    Map<String, Object> result =
        connectorResultHandler.createOutputVariables(responseContent, "hookResult", null, null);

    assertThat(result).containsEntry("hookResult", responseContent);
  }

  @Test
  void resultVariableAllowsABenignStringValueThatHappensToMatchTheForbiddenLiteral() {
    // security-testing-findings#275, T10: the literal appears only as a plain STRING VALUE here,
    // never as an object key, so it can never reach the intrinsic-function executor (which only
    // ever looks for the discriminator as a key). The previous substring-over-serialized-JSON
    // check flagged this anyway, rejecting an entirely benign HTTP response body.
    Object responseContent = Map.of("message", "camunda.function.type");

    Map<String, Object> result =
        connectorResultHandler.createOutputVariables(responseContent, "hookResult", null, null);

    assertThat(result).containsEntry("hookResult", responseContent);
  }

  @Test
  void resultVariableAllowsADocumentReferenceWithoutTreatingItAsForbidden() {
    // A plain document reference must not be mistaken for the forbidden intrinsic-function
    // literal — only IntrinsicFunctionModel.DISCRIMINATOR_KEY is blocked, not document references.
    Object responseContent =
        Map.of(
            "camunda.document.type", "camunda",
            "storeId", "s",
            "documentId", "d");

    Map<String, Object> result =
        connectorResultHandler.createOutputVariables(responseContent, "hookResult", null, null);

    assertThat(result).containsEntry("hookResult", responseContent);
  }

  @Test
  void shouldHandleEmptyResponseBody() {
    // given - simulates HTTP response with empty/null body
    final String resultExpression = "={\"status\": response.status}";
    final Object responseContent = null;

    // when - should not throw exception even though responseContent is null
    final var actual =
        connectorResultHandler.createOutputVariables(responseContent, null, resultExpression, null);

    // then - should evaluate successfully with null values
    assertThat(actual).containsEntry("status", null);
  }

  @Test
  void shouldProvideGoodErrorMessage_WhenResultExpressionReturnsArray() {
    // given - result expression that produces an array
    final String resultExpression = "= [1, 2, 3]";
    final Object responseContent = Map.of();

    // when - should throw exception with clear message
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    responseContent, null, resultExpression, null));

    // then - should indicate that an array was returned and JSON object is expected
    assertThat(exception.getMessage())
        .contains("Result expression must return a JSON object")
        .contains("array")
        .contains("[1,2,3]");
  }

  @Test
  void shouldProvideGoodErrorMessage_WhenResultExpressionReturnsString() {
    // given - result expression that produces a string
    final String resultExpression = "= \"hello\"";
    final Object responseContent = Map.of();

    // when - should throw exception with clear message
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    responseContent, null, resultExpression, null));

    // then - should indicate that a string was returned and JSON object is expected
    assertThat(exception.getMessage())
        .contains("Result expression must return a JSON object")
        .contains("string")
        .contains("\"hello\"");
  }

  @Test
  void shouldProvideGoodErrorMessage_WhenResultExpressionReturnsNumber() {
    // given - result expression that produces a number
    final String resultExpression = "= 42";
    final Object responseContent = Map.of();

    // when - should throw exception with clear message
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    responseContent, null, resultExpression, null));

    // then - should indicate that a number was returned and JSON object is expected
    assertThat(exception.getMessage())
        .contains("Result expression must return a JSON object")
        .contains("number")
        .contains("42");
  }

  @Test
  void shouldProvideGoodErrorMessage_WhenResultExpressionReturnsBoolean() {
    // given - result expression that produces a boolean
    final String resultExpression = "= true";
    final Object responseContent = Map.of();

    // when - should throw exception with clear message
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    responseContent, null, resultExpression, null));

    // then - should indicate that a boolean was returned and JSON object is expected
    assertThat(exception.getMessage())
        .contains("Result expression must return a JSON object")
        .contains("boolean")
        .contains("true");
  }

  @Test
  void ensureErrorExpressionCanNotProduceIntrinsicFunction() {
    // examineErrorExpression previously lacked the same forbidden-literal guard
    // createOutputVariables already had, so an error expression that copies attacker-controlled
    // response data verbatim into its output could smuggle a "camunda.function.type" marker
    // through to the incident's variables, where a document/intrinsic-aware ObjectMapper would
    // execute it during deserialization.
    final Object responseContent =
        Map.of("camunda.function.type", "myfun", "params", List.of("test"));
    final String errorExpression = "=bpmnError(\"CODE\", \"msg\", {leaked: response})";
    final Map<String, String> jobHeaders =
        Map.of(Keywords.ERROR_EXPRESSION_KEYWORD, errorExpression);
    final ErrorExpressionJobContext jobContext =
        new ErrorExpressionJobContext(new ErrorExpressionJobContext.ErrorExpressionJob(3));

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.examineErrorExpression(
                    responseContent, jobHeaders, jobContext, null));

    assertThat(exception)
        .hasMessageContaining(
            "The connector result contains a forbidden literal 'camunda.function.type'");
  }

  @Test
  void createOutputVariablesRejectsABareRootLevelCreateDocumentCall() {
    // =createDocument("...") with no wrapping object would otherwise have the resolved
    // Document's own reference fields (camunda.document.type, storeId, ...) parsed as generic
    // top-level output variables instead of one named variable holding the document reference.
    String resultExpression = "=createDocument(\"aGVsbG8=\")";

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    Map.of(), null, resultExpression, null));

    assertThat(exception).hasMessageContaining("must not be a bare createDocument");
  }

  @Test
  void examineErrorExpressionRejectsABareRootLevelCreateDocumentCallWithoutCreatingADocument() {
    // On the error path this must be rejected BEFORE the factory is called: a bare
    // createDocument(...) error expression would otherwise upload a document and only then fail
    // to parse as a ConnectorError, orphaning the document it just created.
    var mockFactory = Mockito.mock(DocumentFactory.class);
    var handler = new ConnectorResultHandler(objectMapper, mockFactory);
    String errorExpression = "=createDocument(\"aGVsbG8=\")";
    Map<String, String> jobHeaders = Map.of(Keywords.ERROR_EXPRESSION_KEYWORD, errorExpression);
    ErrorExpressionJobContext jobContext =
        new ErrorExpressionJobContext(new ErrorExpressionJobContext.ErrorExpressionJob(3));

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () -> handler.examineErrorExpression(Map.of(), jobHeaders, jobContext, null));

    assertThat(exception).hasMessageContaining("must not be a bare createDocument");
    Mockito.verifyNoInteractions(mockFactory);
  }

  @Test
  void createOutputVariablesRejectsAnArrayRootedResultWithoutCreatingADocument() {
    // The result expression must ultimately parse as a JSON object (checked downstream in
    // parseJsonVarsAsTypeOrThrow), so an array root containing a createDocument() call must be
    // rejected BEFORE the factory is invoked — otherwise a document gets created for a result that
    // was always going to be rejected for its shape, orphaning it.
    var mockFactory = Mockito.mock(DocumentFactory.class);
    var handler = new ConnectorResultHandler(objectMapper, mockFactory);
    String resultExpression = "=[{d: createDocument(\"aGVsbG8=\")}]";

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () -> handler.createOutputVariables(Map.of(), null, resultExpression, null));

    assertThat(exception).hasMessageContaining("must return a JSON object");
    Mockito.verifyNoInteractions(mockFactory);
  }

  @Test
  void forbiddenLiteralRejectionStillFiresWhenACreateDocumentSentinelAppearsInTheSameTree() {
    // A single expression can produce both a forbidden intrinsic-function literal AND a
    // createDocument() sentinel in the same evaluated tree — verifyNoForbiddenLiterals must still
    // throw first, before any document resolution is attempted.
    String resultExpression =
        "={leaked: {\"camunda.function.type\": \"x\", \"params\": []}, myDoc: createDocument(\"aGVsbG8=\")}";

    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.createOutputVariables(
                    Map.of(), null, resultExpression, null));

    assertThat(exception).hasMessageContaining("The connector result contains a forbidden literal");
  }

  @Test
  void resolverRejectsASentinelTaggedWithADifferentEvaluationsNonce() {
    // The createDocument() nonce is scoped per evaluation, not a single per-JVM constant,
    // specifically because a plain FEEL field projection can reveal it (see
    // FeelConnectorFunctionProvider's javadoc): =createDocument(x).connectorResultFunction
    // legitimately returns the nonce as ordinary data to whoever is already authoring that
    // expression. This test proves that learning a nonce this way is worthless against any OTHER
    // evaluation, by simulating an attacker who has captured evaluation A's nonce and planted it
    // in evaluation B's "response" data, hoping evaluation B's resolver mistakes it for a real
    // sentinel.
    Map<String, Object> evaluationAOutput =
        connectorResultHandler.createOutputVariables(
            Map.of(),
            null,
            "={leakedNonce: createDocument(\"aA==\").connectorResultFunction}",
            null);
    String leakedNonce = (String) evaluationAOutput.get("leakedNonce");
    assertThat(leakedNonce).startsWith("createDocument:");

    var victimFactory = Mockito.mock(DocumentFactory.class);
    var victimHandler = new ConnectorResultHandler(objectMapper, victimFactory);
    Object forgedResponse = Map.of("connectorResultFunction", leakedNonce, "value", "aGVsbG8=");

    Map<String, Object> evaluationBOutput =
        victimHandler.createOutputVariables(forgedResponse, null, "={myDoc: response}", null);

    assertThat(evaluationBOutput.get("myDoc")).isInstanceOf(Map.class);
    Mockito.verifyNoInteractions(victimFactory);
  }

  @Test
  void shouldProvideGoodErrorMessage_WhenErrorExpressionReturnsArray() {
    // given - error expression that produces an array (invalid type)
    final Object responseContent = Map.of("status", "error");
    final Map<String, String> jobHeaders = Map.of(Keywords.ERROR_EXPRESSION_KEYWORD, "= [1, 2, 3]");
    // ErrorExpressionJobContext is required as context for FEEL evaluation;
    // the retries count (3) is a dummy value that doesn't affect error message validation
    final ErrorExpressionJobContext jobContext =
        new ErrorExpressionJobContext(new ErrorExpressionJobContext.ErrorExpressionJob(3));

    // when - should throw exception with clear message
    final var exception =
        assertThrows(
            ConnectorInputException.class,
            () ->
                connectorResultHandler.examineErrorExpression(
                    responseContent, jobHeaders, jobContext, null));

    // then - should indicate that an array was returned and "Error expression" is mentioned
    assertThat(exception.getMessage())
        .contains("Error expression must return a JSON object")
        .contains("array")
        .contains("[1,2,3]");
  }

  @Test
  void createOutputVariablesResolvesCreateDocumentInResultExpression() {
    String base64 = Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8));
    String resultExpression =
        "={myDoc: createDocument({content: \"" + base64 + "\", name: \"hello.txt\"})}";

    Map<String, Object> result =
        connectorResultHandler.createOutputVariables(Map.of(), null, resultExpression, null);

    assertThat(result).containsKey("myDoc");
    @SuppressWarnings("unchecked")
    Map<String, Object> documentReference = (Map<String, Object>) result.get("myDoc");
    assertThat(documentReference).containsEntry("camunda.document.type", "camunda");
    assertThat(documentReference).doesNotContainKey("connectorResultFunction");
  }

  @Test
  void createOutputVariablesDoesNotResolveAnInjectedSentinelFromResponseData() {
    // End-to-end injection scenario: a malicious/compromised remote API returns a response body
    // that happens to be shaped exactly like the createDocument() sentinel, guessing the pre-nonce
    // literal discriminator value ("createDocument"). The result expression here is a plain
    // pass-through of the response (no createDocument() call anywhere in the expression itself) —
    // exactly what an ordinary, unsuspecting connector user would write. This must NOT create a
    // document from attacker-controlled bytes: the forged object must survive untouched.
    String attackerBase64 =
        Base64.getEncoder().encodeToString("attacker payload".getBytes(StandardCharsets.UTF_8));
    Map<String, Object> responseContent =
        Map.of(
            "body", Map.of("connectorResultFunction", "createDocument", "value", attackerBase64));
    String resultExpression = "={result: response.body}";

    Map<String, Object> result =
        connectorResultHandler.createOutputVariables(responseContent, null, resultExpression, null);

    @SuppressWarnings("unchecked")
    Map<String, Object> passedThrough = (Map<String, Object>) result.get("result");
    assertThat(passedThrough)
        .containsEntry("connectorResultFunction", "createDocument")
        .containsEntry("value", attackerBase64);
    assertThat(passedThrough.values())
        .noneMatch(v -> v instanceof io.camunda.connector.api.document.Document);
  }

  @Test
  void createOutputVariablesLeavesLargeIntegerUntouchedWhenCreateDocumentIsNotUsed() {
    // Regression test for the fast-path guard in resolveDocumentsAsJson: a result expression
    // that never calls createDocument() must not have its output corrupted by an unconditional
    // parse/walk/reserialize round-trip. Note: FEEL's own number handling (JavaValueMapper)
    // already downcasts any FEEL-evaluated number exceeding Long.MAX_VALUE to a double *before*
    // ConnectorResultHandler ever sees it, so a value that large cannot be used here to
    // distinguish "guard skipped the walk" from "walk happened but no longer corrupts" -- that
    // distinction is covered directly against JsonNode trees in
    // ResultDocumentResolverTest#preservesBigNumberPrecisionForSiblingsOfSentinel. This test
    // instead pins the largest integer FEEL can round-trip exactly (Long.MAX_VALUE) and asserts
    // it survives without corruption.
    String resultExpression = "={bigNumber: " + Long.MAX_VALUE + "}";

    Map<String, Object> result =
        connectorResultHandler.createOutputVariables(Map.of(), null, resultExpression, null);

    assertThat(result.get("bigNumber")).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  void examineErrorExpressionResolvesCreateDocumentInsideVariables() {
    String base64 = Base64.getEncoder().encodeToString("hello".getBytes(StandardCharsets.UTF_8));
    String errorExpression =
        "=bpmnError(\"CODE\", \"message\", {myDoc: createDocument(\"" + base64 + "\")})";
    Map<String, String> headers = Map.of(Keywords.ERROR_EXPRESSION_KEYWORD, errorExpression);

    Optional<ConnectorError> result =
        connectorResultHandler.examineErrorExpression(
            Map.of(),
            headers,
            new ErrorExpressionJobContext(new ErrorExpressionJobContext.ErrorExpressionJob(3)),
            null);

    assertThat(result).isPresent();
    var bpmnError = (BpmnError) result.get();
    @SuppressWarnings("unchecked")
    Map<String, Object> documentReference =
        (Map<String, Object>) bpmnError.variables().get("myDoc");
    assertThat(documentReference).containsEntry("camunda.document.type", "camunda");
  }

  @Test
  void createOutputVariables_resolvesADocumentInTheResultThroughItsOwnPhysicalTenant() {
    // reproduces a real webhook bug: a Document created via the webhook is echoed back through a
    // result expression BEFORE the process instance is created, using the same map-based
    // (multi-tenant) ObjectMapper the runtime uses for property binding elsewhere. Without the
    // PHYSICAL_TENANT_ID_ATTRIBUTE, DocumentDeserializer.resolveDocumentFactory throws "no
    // physical tenant ID attribute was set", which surfaces as an HTTP 422 and no process
    // instance ever gets created.
    var factoryA = Mockito.mock(DocumentFactory.class);
    var factoryB = Mockito.mock(DocumentFactory.class);
    var expectedDocument = Mockito.mock(Document.class);
    Mockito.when(factoryB.resolve(Mockito.any())).thenReturn(expectedDocument);
    var multiTenantMapper =
        new ObjectMapper()
            .registerModule(
                new JacksonModuleDocumentDeserializer(
                    Map.of("tenant-a", factoryA, "tenant-b", factoryB),
                    Mockito.mock(IntrinsicFunctionExecutor.class),
                    JacksonModuleDocumentDeserializer.DocumentModuleSettings.create()));
    var handler =
        new ConnectorResultHandler(multiTenantMapper, Mockito.mock(DocumentFactory.class));

    var documentReference =
        Map.of(
            "camunda.document.type", "camunda",
            "storeId", "store-1",
            "documentId", "doc-1",
            "contentHash", "hash-1");
    var responseContent = Map.of("document", documentReference);

    var result =
        handler.createOutputVariables(responseContent, null, "={document: document}", "tenant-b");

    assertThat(result.get("document")).isEqualTo(expectedDocument);
    Mockito.verifyNoInteractions(factoryA);
  }
}
