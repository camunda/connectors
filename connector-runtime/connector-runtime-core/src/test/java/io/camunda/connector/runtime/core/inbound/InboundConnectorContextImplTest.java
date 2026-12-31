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
package io.camunda.connector.runtime.core.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.EvaluateExpressionCommandStep1.EvaluateExpressionCommandStep2;
import io.camunda.client.api.response.EvaluateExpressionResponse;
import io.camunda.connector.api.annotation.FEEL;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.inbound.ActivityLogTag;
import io.camunda.connector.api.inbound.CorrelationRequest;
import io.camunda.connector.api.inbound.CorrelationResult;
import io.camunda.connector.api.inbound.ElementTemplateDetails;
import io.camunda.connector.api.inbound.Health;
import io.camunda.connector.api.inbound.Severity;
import io.camunda.connector.api.secret.SecretContext;
import io.camunda.connector.api.secret.SecretProvider;
import io.camunda.connector.feel.FeelEngineWrapperException;
import io.camunda.connector.feel.LocalFeelExpressionEvaluator;
import io.camunda.connector.runtime.core.FooBarSecretProvider;
import io.camunda.connector.runtime.core.TestObjectMapperSupplier;
import io.camunda.connector.runtime.core.inbound.InboundConnectorContextImplTest.TestPropertiesClass.InnerObject;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogRegistry;
import io.camunda.connector.runtime.core.inbound.correlation.InboundCorrelationHandler;
import io.camunda.connector.runtime.core.inbound.correlation.MessageCorrelationPoint.StandaloneMessageCorrelationPoint;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails.ValidInboundConnectorDetails;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

class InboundConnectorContextImplTest {
  private final SecretProvider secretProvider = new FooBarSecretProvider();
  private final ObjectMapper mapper = TestObjectMapperSupplier.INSTANCE;
  private final ActivityLogRegistry activityLogRegistry = new ActivityLogRegistry();

  /**
   * Default {@link CamundaClient} stub for tests that don't care about cluster-specific behavior:
   * it forwards each FEEL expression to a {@link LocalFeelExpressionEvaluator} so binding tests can
   * exercise the cluster code path without mocking each expression individually.
   */
  private final CamundaClient camundaClient = camundaClientBackedByLocalFeel();

  private static ValidInboundConnectorDetails getInboundConnectorDefinition(
      Map<String, String> properties) {
    return getInboundConnectorDefinitionWithTenant(properties, "<default>");
  }

  private static ValidInboundConnectorDetails getInboundConnectorDefinitionWithTenant(
      Map<String, String> properties, String tenantId) {
    properties = new HashMap<>(properties);
    properties.put("inbound.type", "io.camunda:connector:1");
    InboundConnectorElement element =
        new InboundConnectorElement(
            properties,
            new StandaloneMessageCorrelationPoint("", "", null, null),
            new ProcessElementWithRuntimeData("bool", 0, 0, "id", tenantId));
    var details = InboundConnectorDetails.of(element.deduplicationId(List.of()), List.of(element));
    assertThat(details).isInstanceOf(ValidInboundConnectorDetails.class);
    return (ValidInboundConnectorDetails) details;
  }

  private static ValidInboundConnectorDetails getInboundConnectorDefinitionWithPhysicalTenant(
      Map<String, String> properties, String physicalTenantId) {
    properties = new HashMap<>(properties);
    properties.put("inbound.type", "io.camunda:connector:1");
    InboundConnectorElement element =
        new InboundConnectorElement(
            properties,
            new StandaloneMessageCorrelationPoint("", "", null, null),
            new ProcessElementWithRuntimeData(
                "bool",
                null,
                null,
                0,
                0,
                "id",
                null,
                null,
                "<default>",
                physicalTenantId,
                new ElementTemplateDetails("Test", "1", "icon"),
                properties));
    var details = InboundConnectorDetails.of(element.deduplicationId(List.of()), List.of(element));
    assertThat(details).isInstanceOf(ValidInboundConnectorDetails.class);
    return (ValidInboundConnectorDetails) details;
  }

  /**
   * Builds a {@link CamundaClient} mock whose {@code newEvaluateExpressionCommand} chain resolves
   * each expression via a real {@link LocalFeelExpressionEvaluator}. Useful for tests that want to
   * verify end-to-end FEEL binding behavior through {@link
   * InboundConnectorContextImpl#bindProperties(Class)} without re-stubbing per expression.
   */
  private static CamundaClient camundaClientBackedByLocalFeel() {
    var local = new LocalFeelExpressionEvaluator();
    var client = mock(CamundaClient.class, RETURNS_DEEP_STUBS);
    var step2 = mock(EvaluateExpressionCommandStep2.class, RETURNS_DEEP_STUBS);
    when(client.newEvaluateExpressionCommand().expression(any()))
        .thenAnswer(invocation -> {
          String expression = invocation.getArgument(0, String.class);
          var response = mock(EvaluateExpressionResponse.class);
          when(response.getResult()).thenAnswer(unused -> local.evaluate(expression));
          when(step2.send().join()).thenReturn(response);
          return step2;
        });
    return client;
  }

  /**
   * Builds a {@link CamundaClient} mock whose {@code newEvaluateExpressionCommand().expression(x)}
   * resolves to the value mapped from {@code x} in {@code expressionToResult}. Useful for verifying
   * that {@link InboundConnectorContextImpl#bindProperties(Class)} forwards each {@code @FEEL}
   * field as its own evaluation through the cluster.
   */
  private static CamundaClient mockClusterEvaluations(Map<String, Object> expressionToResult) {
    var camundaClient = mock(CamundaClient.class, RETURNS_DEEP_STUBS);
    var step2 = mock(EvaluateExpressionCommandStep2.class, RETURNS_DEEP_STUBS);
    when(camundaClient.newEvaluateExpressionCommand().expression(any()))
        .thenAnswer(invocation -> {
          String expression = invocation.getArgument(0, String.class);
          var response = mock(EvaluateExpressionResponse.class);
          when(response.getResult()).thenReturn(expressionToResult.get(expression));
          when(step2.send().join()).thenReturn(response);
          return step2;
        });
    return camundaClient;
  }

  @Test
  void bindProperties_fromActivatedElement_bindsThatElementsProperties() {
    // given a context whose correlation activates a specific element carrying its own raw
    // properties. Issue #6684: element-scoped binding must use the element that actually matched,
    // not the executable's shared/first element.
    var definition = getInboundConnectorDefinition(Map.of("stringMap", "={}"));
    var activatedElement =
        new ProcessElementWithRuntimeData(
            "bool",
            null,
            null,
            0,
            0,
            "activated",
            null,
            null,
            "<default>",
            ProcessElementWithRuntimeData.DEFAULT_PHYSICAL_TENANT_ID,
            new ElementTemplateDetails("t", "1", "icon"),
            Map.of("stringMap", "={\"from\":\"activated-element\"}"));
    var correlationHandler = mock(InboundCorrelationHandler.class);
    when(correlationHandler.correlate(any(), any()))
        .thenReturn(
            new CorrelationResult.Success.ProcessInstanceCreated(
                activatedElement, 1L, "<default>"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            correlationHandler,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    var result = context.correlate(CorrelationRequest.builder().variables(Map.of()).build());

    // then the Success binds the ACTIVATED element's own properties, not the context's
    assertThat(result).isInstanceOf(CorrelationResult.Success.class);
    var bound = ((CorrelationResult.Success) result).bindProperties(TestPropertiesClass.class);
    assertThat(bound.getStringMap()).containsEntry("from", "activated-element");
  }

  @Test
  void correlate_invalidInputFailure_logsActivity() {
    // given a correlation handler reporting an invalid-input failure (e.g. a messageIdExpression
    // resolving to null, issue #8388) as a returned value, not a thrown exception, matching
    // InboundCorrelationHandler#correlateInternal's contract
    var definition = getInboundConnectorDefinition(Map.of("stringMap", "={}"));
    var correlationHandler = mock(InboundCorrelationHandler.class);
    when(correlationHandler.correlate(any(), any()))
        .thenReturn(
            new CorrelationResult.Failure.InvalidInput(
                "messageIdExpression '=request.headers[\"x-github-delivery\"]' resolved to null,"
                    + " expected a non-null String value",
                null));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            correlationHandler,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    var result = context.correlate(CorrelationRequest.builder().variables(Map.of()).build());

    // then
    assertThat(result).isInstanceOf(CorrelationResult.Failure.InvalidInput.class);
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .anySatisfy(log -> {
          assertThat(log.tag()).isEqualTo(ActivityLogTag.CORRELATION);
          assertThat(log.severity()).isEqualTo(Severity.ERROR);
          assertThat(log.message()).contains("resolved to null");
        });
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void correlate_messageSuccess_preservesCorrelationKeyAndLogsData(boolean synchronous) {
    var definition = getInboundConnectorDefinition(Map.of("secret", "secrets.FOO"));
    var element = definition.connectorElements().getFirst().element();
    var correlationKey = FooBarSecretProvider.SECRET_VALUE;
    var correlationHandler = mock(InboundCorrelationHandler.class);
    var success =
        synchronous
            ? new CorrelationResult.Success.MessageCorrelated(
                element, 42L, 123L, "<default>", correlationKey)
            : new CorrelationResult.Success.MessagePublished(
                element, 123L, "<default>", correlationKey);
    when(correlationHandler.correlate(any(), any())).thenReturn(success);
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            correlationHandler,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    var result = context.correlate(CorrelationRequest.builder().variables(Map.of()).build());

    if (synchronous) {
      assertThat(((CorrelationResult.Success.MessageCorrelated) result).correlationKey())
          .isEqualTo(correlationKey);
    } else {
      assertThat(((CorrelationResult.Success.MessagePublished) result).correlationKey())
          .isEqualTo(correlationKey);
    }
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.tag()).isEqualTo(ActivityLogTag.CORRELATION);
          assertThat(log.severity()).isEqualTo(Severity.INFO);
          assertThat(log.data())
              .containsEntry("messageKey", 123L)
              .containsEntry("correlationKey", "***");
          if (synchronous) {
            assertThat(log.data()).containsEntry("processInstanceKey", 42L);
          }
        });
  }

  @Test
  void create_stampsTheElementsPhysicalTenantIdWhenRequestHasNone() {
    var element =
        new InboundConnectorElement(
            Map.of("inbound.type", "io.camunda:connector:1"),
            new StandaloneMessageCorrelationPoint("", "", null, null),
            new ProcessElementWithRuntimeData(
                "bool",
                null,
                null,
                0,
                0,
                "id",
                null,
                null,
                "<default>",
                "tenant-a",
                new ElementTemplateDetails("t", "1", "icon"),
                Map.of()));
    var definition =
        (ValidInboundConnectorDetails)
            InboundConnectorDetails.of(element.deduplicationId(List.of()), List.of(element));
    var documentFactory = mock(DocumentFactory.class);
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            documentFactory,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    var request =
        DocumentCreationRequest.from(new ByteArrayInputStream("hello".getBytes())).build();

    context.create(request);

    var captor = ArgumentCaptor.forClass(DocumentCreationRequest.class);
    verify(documentFactory).create(captor.capture());
    assertThat(captor.getValue().physicalTenantId()).isEqualTo("tenant-a");
  }

  @Test
  void bindProperties_shouldThrowExceptionWhenWrongFormat() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("stringMap", "={{\"key\":\"value\"}"));
    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    // when and then
    RuntimeException exception =
        assertThrows(
            RuntimeException.class,
            () -> inboundConnectorContext.bindProperties(TestPropertiesClass.class));
    // Outer wrapper from bindProperties; the FEEL failure surfaces in the cause chain.
    assertThat(exception).hasMessageContaining("Failed to bind process instance properties");
    assertThat(exception).hasStackTraceContaining(FeelEngineWrapperException.class.getName());
    assertThat(exception).hasStackTraceContaining("Failed to evaluate expression");
  }

  @Test
  void bindProperties_secretContextCarriesTheElementsPhysicalTenantId() {
    // given a connector deployed on a specific engine, secrets must be resolved against that
    // engine's physical tenant so multi-engine runtimes can scope secret lookups per cluster
    var definition =
        getInboundConnectorDefinitionWithPhysicalTenant(
            Map.of("stringMap", "={}", "token", "secrets.FOO"), "engine-1");
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("FOO"), any())).thenReturn("bar");
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    context.bindProperties(TestPropertiesClass.class);

    // then
    var secretContext = ArgumentCaptor.forClass(SecretContext.class);
    verify(secretProvider).getSecret(eq("FOO"), secretContext.capture());
    assertThat(secretContext.getValue().physicalTenantId()).isEqualTo("engine-1");
    assertThat(secretContext.getValue().tenantId()).isEqualTo("<default>");
  }

  private static InboundConnectorElement elementWithProperties(
      String elementId, Map<String, String> properties) {
    var rawProperties = new HashMap<>(properties);
    rawProperties.put("inbound.type", "io.camunda:connector:1");
    return new InboundConnectorElement(
        rawProperties,
        new StandaloneMessageCorrelationPoint("", "", null, null),
        new ProcessElementWithRuntimeData(
            "bool",
            null,
            null,
            0,
            0,
            elementId,
            null,
            null,
            "<default>",
            ProcessElementWithRuntimeData.DEFAULT_PHYSICAL_TENANT_ID,
            new ElementTemplateDetails("Test", "1", "icon"),
            rawProperties));
  }

  private static ValidInboundConnectorDetails detailsOf(
      List<String> deduplicationScope, InboundConnectorElement... elements) {
    var grouped = List.of(elements);
    return (ValidInboundConnectorDetails)
        InboundConnectorDetails.of(
            grouped.getFirst().deduplicationId(deduplicationScope), grouped, deduplicationScope);
  }

  private InboundConnectorContextImpl filteringContext(
      ValidInboundConnectorDetails details, SecretProvider secretProvider) {
    return filteringContext(details, secretProvider, null);
  }

  private InboundConnectorContextImpl filteringContext(
      ValidInboundConnectorDetails details,
      SecretProvider secretProvider,
      InboundCorrelationHandler correlationHandler) {
    return new InboundConnectorContextImpl(
        secretProvider,
        e -> {},
        mock(DocumentFactory.class),
        details,
        correlationHandler,
        e -> {},
        mapper,
        activityLogRegistry,
        camundaClient,
        true);
  }

  private static final ObjectMapper PROBE_MAPPER = new ObjectMapper();

  /**
   * The declared-secret allow-list this feature builds is scoped by field path (see {@link
   * InboundConnectorContextImpl#declaredSecretNames}), so the probe must sit under the same
   * property name the secret was declared under for a match to be possible.
   */
  private static String replace(InboundConnectorContextImpl context, String field, String text) {
    ObjectNode probe = PROBE_MAPPER.createObjectNode().put(field, text);
    return context
        .getSecretHandler()
        .replaceSecrets(probe, new SecretContext("t", "p"))
        .get(field)
        .asText();
  }

  @Test
  void secretFilterEnabled_resolvesADeclaredSecret() {
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("DECLARED"), any())).thenReturn("resolved");
    var context =
        filteringContext(
            getInboundConnectorDefinition(Map.of("token", "secrets.DECLARED")), secretProvider);

    assertThat(replace(context, "token", "secrets.DECLARED")).isEqualTo("resolved");
  }

  @Test
  void secretFilterEnabled_resolvesADeclaredSecretInBraceSyntax() {
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("BRACED"), any())).thenReturn("resolved");
    var context =
        filteringContext(
            getInboundConnectorDefinition(Map.of("token", "{{ secrets.BRACED }}")), secretProvider);

    assertThat(replace(context, "token", "{{ secrets.BRACED }}")).isEqualTo("resolved");
  }

  @Test
  void secretFilterEnabled_leavesAnUndeclaredSecret() {
    var secretProvider = mock(SecretProvider.class);
    var context =
        filteringContext(
            getInboundConnectorDefinition(Map.of("token", "secrets.DECLARED")), secretProvider);

    assertThat(replace(context, "token", "secrets.INJECTED")).isEqualTo("secrets.INJECTED");
    verify(secretProvider, never()).getSecret(eq("INJECTED"), any());
  }

  @Test
  void secretFilterEnabled_resolvesASecretOfARetainedElementDroppedByAHotSwap() {
    var scope = List.of("shared");
    var kept = elementWithProperties("a", Map.of("shared", "x"));
    var dropped =
        elementWithProperties("b", Map.of("shared", "x", "stringMap", "={\"k\":\"secrets.KEPT\"}"));
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("KEPT"), any())).thenReturn("kept-value");
    var correlationHandler = mock(InboundCorrelationHandler.class);
    when(correlationHandler.correlate(any(), any()))
        .thenReturn(
            new CorrelationResult.Success.ProcessInstanceCreated(
                dropped.element(), 1L, "<default>"));
    var context =
        filteringContext(detailsOf(scope, kept, dropped), secretProvider, correlationHandler);
    var success =
        (CorrelationResult.Success)
            context.correlate(CorrelationRequest.builder().variables(Map.of()).build());
    assertThat(success.bindProperties(TestPropertiesClass.class).getStringMap())
        .containsEntry("k", "kept-value");

    context.updateConnectorDetails(detailsOf(scope, kept));

    assertThat(success.bindProperties(TestPropertiesClass.class).getStringMap())
        .containsEntry("k", "kept-value");
  }

  @Test
  void updateConnectorDetails_rejectsIncompatibleDetails() {
    var scope = List.of("shared");
    var context =
        filteringContext(
            detailsOf(scope, elementWithProperties("a", Map.of("shared", "x"))),
            mock(SecretProvider.class));
    var incompatible = detailsOf(scope, elementWithProperties("a", Map.of("shared", "y")));

    var thrown =
        assertThrows(
            IllegalArgumentException.class, () -> context.updateConnectorDetails(incompatible));

    assertThat(thrown.getMessage())
        .startsWith("New InboundConnectorDetails are not compatible with the existing ones.")
        .contains("properties mismatch");
  }

  @Test
  void secretFilterEnabled_leavesASecretOnlyASiblingElementDeclares() {
    var scope = List.of("shared");
    var bound = elementWithProperties("a", Map.of("shared", "x", "token", "secrets.OWN"));
    var sibling = elementWithProperties("b", Map.of("shared", "x", "token", "secrets.ONLY_B"));
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("OWN"), any())).thenReturn("own-value");
    when(secretProvider.getSecret(eq("ONLY_B"), any())).thenReturn("leaked-b-value");
    var context = filteringContext(detailsOf(scope, bound, sibling), secretProvider);

    assertThat(replace(context, "token", "secrets.OWN")).isEqualTo("own-value");
    assertThat(replace(context, "token", "secrets.ONLY_B")).isEqualTo("secrets.ONLY_B");
    verify(secretProvider, never()).getSecret(eq("ONLY_B"), any());
  }

  @Test
  void secretFilterEnabled_leavesASecretNamedOnlyByAnotherSecretsValue() {
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("CHAIN_ROOT"), any())).thenReturn("secrets.CHAINED");
    when(secretProvider.getSecret(eq("CHAINED"), any())).thenReturn("leaked-value");
    var context =
        filteringContext(
            getInboundConnectorDefinition(Map.of("token", "{{secrets.CHAIN_ROOT}}")),
            secretProvider);

    assertThat(replace(context, "token", "{{secrets.CHAIN_ROOT}}")).isEqualTo("secrets.CHAINED");
    verify(secretProvider, never()).getSecret(eq("CHAINED"), any());
  }

  @Test
  void secretFilterEnabled_leavesASecretNamedOnlyByASiblingFieldsResolvedValue() {
    // tokenA resolves to a piece of text that happens to name secrets.SIBLING_ONLY, a secret
    // declared only under the unrelated tokenB field. Even though the chained text surfaces
    // during tokenA's own replacement pass, it must not resolve a secret scoped to a different
    // field path.
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("CHAIN_ROOT"), any())).thenReturn("secrets.SIBLING_ONLY");
    when(secretProvider.getSecret(eq("SIBLING_ONLY"), any())).thenReturn("leaked-value");
    var context =
        filteringContext(
            getInboundConnectorDefinition(
                Map.of("tokenA", "{{secrets.CHAIN_ROOT}}", "tokenB", "secrets.SIBLING_ONLY")),
            secretProvider);

    assertThat(replace(context, "tokenA", "{{secrets.CHAIN_ROOT}}"))
        .isEqualTo("secrets.SIBLING_ONLY");
    verify(secretProvider, never()).getSecret(eq("SIBLING_ONLY"), any());
  }

  @Test
  void secretFilterEnabled_leavesASecretDeclaredOnlyInTheNewForm() {
    var secretProvider = mock(SecretProvider.class);
    when(secretProvider.getSecret(eq("API_KEY"), any())).thenReturn("leaked-via-legacy-path");
    var context =
        filteringContext(
            getInboundConnectorDefinition(Map.of("newForm", "=camunda.secrets.API_KEY")),
            secretProvider);

    assertThat(replace(context, "newForm", "secrets.API_KEY")).isEqualTo("secrets.API_KEY");
    verify(secretProvider, never()).getSecret(eq("API_KEY"), any());
  }

  @Test
  void getDefinition_reportsTheElementsPhysicalTenantId() {
    var definition =
        getInboundConnectorDefinitionWithPhysicalTenant(Map.of("stringMap", "={}"), "engine-1");
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    assertThat(context.getDefinition().physicalTenantId()).isEqualTo("engine-1");
  }

  @Test
  void bindProperties_shouldParseNullValue() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("stringMap", "={\"keyString\":null}"));
    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    // when
    TestPropertiesClass propertiesAsType =
        inboundConnectorContext.bindProperties(TestPropertiesClass.class);
    // then
    assertThat(propertiesAsType.getStringMap().containsKey("keyString")).isTrue();
    assertThat(propertiesAsType.getStringMap().get("keyString")).isNull();
  }

  @Test
  void bindProperties_shouldParseStringAsString() {
    // given
    var definition =
        getInboundConnectorDefinition(
            Map.of(
                "mapWithStringListWithNumbers",
                "={key:[\"34\", \"45\", \"890\",\"0\",\"16785\"]}"));
    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    // when
    TestPropertiesClass propertiesAsType =
        inboundConnectorContext.bindProperties(TestPropertiesClass.class);
    // then
    assertThat(propertiesAsType.getMapWithStringListWithNumbers().get("key").getFirst())
        .isInstanceOf(String.class);
  }

  @Test
  void bindProperties_shouldParseAllObject() {
    // Given
    var definition =
        getInboundConnectorDefinition(
            Map.of(
                "stringMap",
                "={\"keyString\":\"valueString\"}",
                "stringMapMap",
                "={\"keyString\":{\"innerKeyString\":\"innerValueString\"}}",
                "stringList",
                "=[\"value1\", \"value2\", \"value3\"]",
                "numberList",
                "=[34, -45, 890, 0, -16785]",
                "str",
                "foo",
                "bool",
                "=true",
                "mapWithNumberList",
                "={\"key\":[43, 0, -123]}",
                "mapWithStringListWithNumbers",
                "={\"key\":[\"34\", \"45\", \"890\",\"0\",\"16785\"]}",
                "stringNumberList",
                "=[\"34\", \"-45\", \"890\", \"0\", \"-16785\"]",
                "stringObjectMap",
                "={\"innerObject\":{\"stringList\":[\"innerList\"], \"bool\":true}}"));
    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    // when
    TestPropertiesClass propertiesAsType =
        inboundConnectorContext.bindProperties(TestPropertiesClass.class);
    // then
    assertThat(propertiesAsType).isEqualTo(createTestClass());
  }

  @Test
  void getProperties_shouldNotParseFeel() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("stringMap", "={\"keyString\":null}"));

    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    Map<String, Object> properties = inboundConnectorContext.getProperties();

    // then
    assertThat(properties.get("stringMap")).isEqualTo("={\"keyString\":null}");
  }

  @Test
  void reportHealth_shouldLogInfoSeverityWhenStatusIsUp() {
    // given
    var definition = getInboundConnectorDefinition(Map.of());
    var health = Health.up();
    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    inboundConnectorContext.reportHealth(health);

    // then
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.tag()).isEqualTo(ActivityLogTag.HEALTH);
          assertThat(log.healthChange()).isEqualTo(health);
          assertThat(log.severity()).isEqualTo(Severity.INFO);
        });
  }

  @Test
  void log_masksASecretResolvedForThisConnector() {
    // given a connector declaring a legacy secret this context can resolve
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when an activity's message happens to carry the resolved value
    context.log(activity -> activity.withSeverity(Severity.ERROR).withMessage("token was bar"));

    // then the logged message has the value masked
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> assertThat(log.message()).isEqualTo("token was ***"));
  }

  @Test
  void log_withholdsMessageWhenSecretValuesCannotBeFetched() {
    // given a provider that fails to resolve the declared secret
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var failingProvider = mock(SecretProvider.class);
    when(failingProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("down"));
    var context =
        new InboundConnectorContextImpl(
            failingProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    context.log(activity -> activity.withSeverity(Severity.ERROR).withMessage("token was bar"));

    // then the raw message is withheld rather than published unmasked
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.message()).doesNotContain("bar");
          assertThat(log.message()).contains("withheld");
        });
  }

  @Test
  void reportHealth_masksASecretInTheErrorMessage() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the reported health carries the resolved value in its error
    context.reportHealth(Health.down(new RuntimeException("token was bar")));

    // then it is masked both in the stored health and in the activity log
    assertThat(context.getHealth().getError().message()).doesNotContain("bar");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(
            log -> assertThat(log.healthChange().getError().message()).doesNotContain("bar"));
  }

  @Test
  void reportHealth_dedupesIdenticalHealthAfterMasking() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the same failure is reported twice
    context.reportHealth(Health.down(new RuntimeException("token was bar")));
    context.reportHealth(Health.down(new RuntimeException("token was bar")));

    // then the second report is deduped against the masked, not the raw, health
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs).hasSize(1);
  }

  @Test
  void reportHealth_doesNotDedupeTwoDifferentUnmaskableFailures() {
    // given a provider that is down, so every health report is withheld
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var downProvider = mock(SecretProvider.class);
    when(downProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("down"));
    var context =
        new InboundConnectorContextImpl(
            downProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when two distinct failures are reported during the outage
    context.reportHealth(Health.down(new RuntimeException("kafka broker unreachable")));
    context.reportHealth(Health.down(new RuntimeException("deserialization failed")));

    // then both are logged rather than the second being deduped against the first
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs).hasSize(2);
  }

  @Test
  void reportHealth_masksASecretInTheDetails() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the reported health carries the resolved value in its details, also nested
    context.reportHealth(
        Health.up(
            Map.of(
                "detail",
                "token was bar",
                "nested",
                Map.of("values", List.of("bar", 42)),
                "port",
                8080)));

    // then it is masked in the stored health, in the health change and in the log message
    var details = context.getHealth().getDetails();
    assertThat(details)
        .containsEntry("detail", "token was ***")
        .containsEntry("nested", Map.of("values", List.of("***", 42)))
        .containsEntry("port", 8080);
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.message()).doesNotContain("bar");
          assertThat(log.healthChange().getDetails()).isEqualTo(details);
        });
  }

  @Test
  void reportHealth_withholdsDetailsWhenSecretValuesCannotBeFetched() {
    // given a provider that fails to resolve the declared secret
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var failingProvider = mock(SecretProvider.class);
    when(failingProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("down"));
    var context =
        new InboundConnectorContextImpl(
            failingProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when an UP health is reported twice with details that may hold the value
    context.reportHealth(Health.up("detail", "token was bar"));
    context.reportHealth(Health.up("detail", "token was bar"));

    // then the details are withheld, and an unverifiable health is never deduped
    assertThat(context.getHealth().getDetails().toString())
        .doesNotContain("bar")
        .contains("withheld");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs).hasSize(2).allSatisfy(log -> assertThat(log.message()).doesNotContain("bar"));
  }

  @Test
  void log_masksASecretInTheActivityData() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when an activity's data carries the resolved value, as a value and as a key
    context.log(activity ->
        activity
            .withSeverity(Severity.INFO)
            .withMessage("received")
            .withData(Map.of("header", "Bearer bar", "bar", true, "count", 3)));

    // then the logged data has the value masked and keeps everything else as it was
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log ->
            assertThat(log.data())
                .containsOnly(
                    Map.entry("header", "Bearer ***"),
                    Map.entry("***", true),
                    Map.entry("count", 3)));
  }

  @Test
  void reportHealth_masksANumericSecretInValuesAndKeys() throws Exception {
    // given a secret whose value is a number
    var definition = getInboundConnectorDefinition(Map.of("pin", "secrets.PIN"));
    var pinProvider =
        new SecretProvider() {
          @Override
          public String getSecret(String name, SecretContext secretContext) {
            return "PIN".equals(name) ? "123456" : null;
          }
        };
    var context =
        new InboundConnectorContextImpl(
            pinProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the details hold it as a number, also nested, and as a numeric key of a nested map
    context.reportHealth(
        Health.up(
            Map.of(
                "pin", 123456,
                "nested", Map.of(123456L, "seen", 7, "kept"),
                "values", List.of(123456, 42))));

    // then it is masked in the details, in the health change and in the published JSON
    var details = context.getHealth().getDetails();
    assertThat(details)
        .containsEntry("pin", "***")
        .containsEntry("nested", Map.of("***", "seen", 7, "kept"))
        .containsEntry("values", List.of("***", 42));
    assertThat(mapper.writeValueAsString(context.getHealth())).doesNotContain("123456");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> assertThat(log.healthChange().getDetails()).isEqualTo(details));
  }

  @Test
  void log_masksANumericSecretInTheActivityData() throws Exception {
    // given a secret whose value is a number
    var definition = getInboundConnectorDefinition(Map.of("pin", "secrets.PIN"));
    var pinProvider =
        new SecretProvider() {
          @Override
          public String getSecret(String name, SecretContext secretContext) {
            return "PIN".equals(name) ? "123456" : null;
          }
        };
    var context =
        new InboundConnectorContextImpl(
            pinProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when an activity's data carries it as a number, and as a numeric key of a nested map
    context.log(activity ->
        activity
            .withSeverity(Severity.INFO)
            .withMessage("received")
            .withData(Map.of("pin", 123456, "byPin", Map.of(123456, true), "count", 3)));

    // then the logged data has it masked and keeps everything else as it was
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.data())
              .containsOnly(
                  Map.entry("pin", "***"),
                  Map.entry("byPin", Map.of("***", true)),
                  Map.entry("count", 3));
          assertThat(mapper.writeValueAsString(log.data())).doesNotContain("123456");
        });
  }

  @Test
  void reportHealth_masksASecretThatFormattingTheDetailsJoinsTogether() {
    // given a secret that a details key and its value print as, though neither shows it alone
    var definition = getInboundConnectorDefinition(Map.of("pair", "secrets.PAIR"));
    var context = contextWithSecrets(Map.of("PAIR", "region=eu"), definition);

    // when
    context.reportHealth(Health.up(Map.of("region", "eu")));

    // then the details are withheld, and neither the message nor the logged line shows the pair
    assertThat(context.getHealth().getDetails().toString())
        .doesNotContain("region=eu")
        .contains("withheld");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.message()).doesNotContain("region=eu");
          // ActivityLogRegistry writes the whole activity, data and health included, to the log
          assertThat(log.toString()).doesNotContain("region=eu");
        });
  }

  @Test
  void log_withholdsDataWhoseMapKeyPrintsASecret() throws Exception {
    // given a secret that a map used as a key prints as, though neither its key nor value shows it
    var definition = getInboundConnectorDefinition(Map.of("pair", "secrets.PAIR"));
    var context = contextWithSecrets(Map.of("PAIR", "region=eu"), definition);

    // when the activity's data has such a key, which JSON writes with its toString()
    context.log(activity ->
        activity
            .withSeverity(Severity.INFO)
            .withMessage("received")
            .withData(Map.of("byRegion", Map.of(Map.of("region", "eu"), 1))));

    // then the data is withheld, so neither the log line nor the JSON shows the pair
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.data().toString()).contains("withheld");
          assertThat(log.toString()).doesNotContain("region=eu");
          assertThat(new ObjectMapper().writeValueAsString(log.data())).doesNotContain("region=eu");
        });
  }

  @Test
  void log_keepsTheCheckedValueOfAMutableNumber() throws Exception {
    // given a numeric secret
    var definition = getInboundConnectorDefinition(Map.of("pin", "secrets.PIN"));
    var context = contextWithSecrets(Map.of("PIN", "4242"), definition);
    var count = new AtomicLong(7);

    // when the activity's data holds a mutable number, which the caller changes to the secret later
    context.log(activity ->
        activity.withSeverity(Severity.INFO).withMessage("received").withData("count", count));
    count.set(4242);

    // then the kept value is the one that was checked
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.toString()).doesNotContain("4242");
          assertThat(new ObjectMapper().writeValueAsString(log.data())).isEqualTo("{\"count\":7}");
        });
  }

  @Test
  void reportHealth_doesNotKeepTheCallersEmptyDetails() {
    // given a secret, and empty details the caller still holds
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.TOKEN"));
    var context = contextWithSecrets(Map.of("TOKEN", "s3cret-token"), definition);
    var details = new HashMap<String, Object>();

    // when the caller fills the details after reporting
    context.reportHealth(Health.up(details));
    details.put("token", "s3cret-token");

    // then the reported health doesn't show what was added
    assertThat(context.getHealth().getDetails()).isEmpty();
    assertThat(context.getHealth().toString()).doesNotContain("s3cret-token");
  }

  enum Lang {
    PYTHON;

    @JsonValue
    String json() {
      return "s3cret-lang";
    }
  }

  enum Shown {
    ON;

    @Override
    public String toString() {
      return "s3cret-shown";
    }
  }

  @Test
  void reportHealth_masksAnEnumByItsJsonValueAndItsStringForm() throws Exception {
    // given secrets that one enum publishes through @JsonValue and another prints as toString()
    var definition =
        getInboundConnectorDefinition(Map.of("a", "secrets.LANG", "b", "secrets.SHOWN"));
    var context =
        contextWithSecrets(Map.of("LANG", "s3cret-lang", "SHOWN", "s3cret-shown"), definition);

    // when the details hold both
    context.reportHealth(Health.up(Map.of("lang", Lang.PYTHON, "shown", Shown.ON)));

    // then each is published as its masked JSON form, and the message shows neither secret
    var details = context.getHealth().getDetails();
    assertThat(details).containsEntry("lang", "***").containsEntry("shown", "ON");
    assertThat(mapper.writeValueAsString(context.getHealth())).doesNotContain("s3cret");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> assertThat(log.message()).doesNotContain("s3cret"));
  }

  enum Login {
    ADMIN;

    @JsonValue
    Map<String, String> json() {
      return Map.of("user", "DOMAIN\\password");
    }
  }

  @Test
  void reportHealth_masksTheJsonEscapedFormOfASecret() throws Exception {
    // given a secret with a backslash, which JSON writes escaped, and no bind that captured it
    var definition = getInboundConnectorDefinition(Map.of("login", "secrets.LOGIN"));
    var context = contextWithSecrets(Map.of("LOGIN", "DOMAIN\\password"), definition);

    // when the details hold an enum whose @JsonValue is an object containing the secret
    context.reportHealth(Health.up(Map.of("login", Login.ADMIN)));

    // then its escaped form is masked too
    assertThat(context.getHealth().getDetails()).containsEntry("login", "{\"user\":\"***\"}");
    assertThat(mapper.writeValueAsString(context.getHealth())).doesNotContain("password");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> assertThat(log.toString()).doesNotContain("password"));
  }

  @Test
  void reportHealth_withholdsDetailsWhoseJsonShowsASecret() throws Exception {
    // given a secret that a list's JSON form shows, though its elements and toString() don't
    var definition = getInboundConnectorDefinition(Map.of("creds", "secrets.CREDS"));
    var context = contextWithSecrets(Map.of("CREDS", "[\"alice\",\"p@ss\"]"), definition);

    // when
    context.reportHealth(Health.up(Map.of("credentials", List.of("alice", "p@ss"))));

    // then the details are withheld, so the JSON the health endpoints publish doesn't show it
    assertThat(context.getHealth().getDetails().toString()).contains("withheld");
    assertThat(mapper.writeValueAsString(context.getHealth())).doesNotContain("p@ss");
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.message()).doesNotContain("p@ss");
          assertThat(mapper.writeValueAsString(log.healthChange())).doesNotContain("p@ss");
        });
  }

  @Test
  void log_withholdsDataWhoseJsonShowsASecret() throws Exception {
    // given a secret that a list's JSON form shows, though its elements and toString() don't
    var definition = getInboundConnectorDefinition(Map.of("creds", "secrets.CREDS"));
    var context = contextWithSecrets(Map.of("CREDS", "[\"alice\",\"p@ss\"]"), definition);

    // when
    context.log(activity ->
        activity
            .withSeverity(Severity.INFO)
            .withMessage("received")
            .withData(Map.of("credentials", List.of("alice", "p@ss"))));

    // then the data is withheld, so the JSON the activity endpoints publish doesn't show it
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.data().toString()).contains("withheld");
          assertThat(mapper.writeValueAsString(log.data())).doesNotContain("p@ss");
        });
  }

  private InboundConnectorContextImpl contextWithSecrets(
      Map<String, String> secrets, ValidInboundConnectorDetails definition) {
    var provider =
        new SecretProvider() {
          @Override
          public String getSecret(String name, SecretContext secretContext) {
            return secrets.get(name);
          }
        };
    return new InboundConnectorContextImpl(
        provider, e -> {}, definition, null, e -> {}, mapper, activityLogRegistry, camundaClient);
  }

  @Test
  void reportHealth_publishesAnObjectAsItsMaskedStringForm() throws Exception {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the details hold a bean whose getter returns the value, and the value as a char[]
    context.reportHealth(
        Health.up(Map.of("credentials", new Credentials("bar"), "password", "bar".toCharArray())));

    // then neither reaches the JSON that the health endpoints publish
    var details = context.getHealth().getDetails();
    assertThat(details)
        .containsEntry("credentials", "Credentials")
        .containsEntry("password", "***");
    assertThat(mapper.writeValueAsString(context.getHealth())).doesNotContain("bar");
  }

  @Test
  void reportHealth_replacesACircularReferenceInTheDetails() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    var details = new HashMap<String, Object>();
    details.put("detail", "token was bar");
    details.put("self", details);
    var list = new ArrayList<Object>();
    list.add("bar");
    list.add(list);
    details.put("list", list);
    var array = new Object[2];
    array[0] = "bar";
    array[1] = array;
    details.put("array", array);

    // when
    context.reportHealth(Health.up(details));

    // then the health is recorded, masked, with each repeat replaced
    assertThat(context.getHealth().getDetails())
        .containsEntry("detail", "token was ***")
        .containsEntry("self", "[circular reference]")
        .containsEntry("list", List.of("***", "[circular reference]"))
        .containsEntry("array", List.of("***", "[circular reference]"));
  }

  @Test
  void log_replacesACircularReferenceInTheActivityData() {
    // given
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);
    var nested = new HashMap<String, Object>();
    nested.put("header", "Bearer bar");
    nested.put("parent", nested);

    // when
    context.log(activity ->
        activity.withSeverity(Severity.INFO).withMessage("received").withData("nested", nested));

    // then
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log ->
            assertThat(log.data())
                .containsEntry(
                    "nested", Map.of("header", "Bearer ***", "parent", "[circular reference]")));
  }

  // a bean whose JSON form shows the token but whose string form does not
  public static final class Credentials {
    private final String token;

    Credentials(String token) {
      this.token = token;
    }

    public String getToken() {
      return token;
    }

    @Override
    public String toString() {
      return "Credentials";
    }
  }

  @Test
  void log_withholdsActivityDataWhenSecretValuesCannotBeFetched() {
    // given a provider that fails to resolve the declared secret
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var failingProvider = mock(SecretProvider.class);
    when(failingProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("down"));
    var context =
        new InboundConnectorContextImpl(
            failingProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    context.log(activity -> activity.withSeverity(Severity.INFO).withData("header", "Bearer bar"));

    // then the raw data is withheld rather than published unmasked
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.data().toString()).doesNotContain("bar").contains("withheld");
        });
  }

  @Test
  void log_masksASecretThatRotatedAfterItWasBound() {
    // given a provider that resolves FOO to one value at bind time and a different one on re-read
    var definition = getInboundConnectorDefinition(Map.of("token", "secrets.FOO"));
    var rotatingProvider = mock(SecretProvider.class);
    when(rotatingProvider.getSecret(eq("FOO"), any())).thenReturn("old-value");
    when(rotatingProvider.fetchAll(any(), any())).thenReturn(List.of("new-value"));
    var context =
        new InboundConnectorContextImpl(
            rotatingProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the bound value is used, binding first so it is actually substituted and captured
    context.getProperties();
    context.log(
        activity -> activity.withSeverity(Severity.ERROR).withMessage("token was old-value"));

    // then the bound value is redacted even though a re-read would return a different one
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs).last().satisfies(log -> assertThat(log.message()).isEqualTo("token was ***"));
  }

  @Test
  void log_withholdsMessageWhenTheReReadComesBackShort() {
    // given a provider declaring two secrets but only resolving one of them on re-read
    var definition = getInboundConnectorDefinition(Map.of("a", "secrets.FOO", "b", "secrets.BAR"));
    var partialProvider = mock(SecretProvider.class);
    when(partialProvider.fetchAll(any(), any())).thenReturn(List.of("only-one-value"));
    var context =
        new InboundConnectorContextImpl(
            partialProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when nothing was ever bound, so only the (incomplete) re-read is available
    context.log(activity -> activity.withSeverity(Severity.ERROR).withMessage("token was leaked"));

    // then the message is withheld rather than published with only one of the two values masked
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> assertThat(log.message()).contains("withheld"));
  }

  @Test
  void log_masksASecretDeclaredOnlyByAGroupedSiblingElement() {
    // given a group where only the sibling element (not this context's representative one)
    // declares a secret
    var scope = List.of("shared");
    var representative = elementWithProperties("a", Map.of("shared", "x"));
    var sibling = elementWithProperties("b", Map.of("shared", "x", "token", "secrets.FOO"));
    var correlationHandler = mock(InboundCorrelationHandler.class);
    when(correlationHandler.correlate(any(), any()))
        .thenReturn(
            new CorrelationResult.Success.ProcessInstanceCreated(
                sibling.element(), 1L, "<default>"));
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            mock(DocumentFactory.class),
            detailsOf(scope, representative, sibling),
            correlationHandler,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when the sibling is the one activated and bound
    var success =
        (CorrelationResult.Success)
            context.correlate(CorrelationRequest.builder().variables(Map.of()).build());
    success.bindProperties(TokenHolder.class);
    context.log(activity -> activity.withSeverity(Severity.ERROR).withMessage("token was bar"));

    // then its secret is still redacted, even though it is absent from the representative
    // element's own properties
    var logs =
        activityLogRegistry.getLogs(
            ExecutableId.fromDeduplicationId(context.getDefinition().deduplicationId()));
    assertThat(logs).last().satisfies(log -> assertThat(log.message()).isEqualTo("token was ***"));
  }

  private record TokenHolder(String token) {}

  @Test
  void bindProperties_shouldForwardClusterVariableExpressionToCluster() {
    // given a property referencing a cluster-scoped variable (e.g. camunda.vars.env.*)
    var definition =
        getInboundConnectorDefinitionWithTenant(
            Map.of("str", "=camunda.vars.env.MY_API_KEY"), "tenant-1");
    var camundaClient = mock(CamundaClient.class, RETURNS_DEEP_STUBS);
    var step2 = mock(EvaluateExpressionCommandStep2.class, RETURNS_DEEP_STUBS);
    var response = mock(EvaluateExpressionResponse.class);
    var expressionCaptor = ArgumentCaptor.forClass(String.class);
    when(camundaClient.newEvaluateExpressionCommand().expression(expressionCaptor.capture()))
        .thenReturn(step2);
    when(step2.send().join()).thenReturn(response);
    when(response.getResult()).thenReturn("resolved-api-key");

    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then the cluster receives the expression verbatim and the result is bound
    assertThat(expressionCaptor.getValue()).contains("camunda.vars.env.MY_API_KEY");
    assertThat(result.str).isEqualTo("resolved-api-key");
    // tenant must be propagated so cluster variables can be resolved against the right scope
    verify(step2).tenantId(eq("tenant-1"));
  }

  @Test
  void bindProperties_shouldUseCamundaClientEvaluatorWithTenantId() {
    // given
    var definition =
        getInboundConnectorDefinitionWithTenant(Map.of("str", "= anything"), "tenant-1");
    var camundaClient = mock(CamundaClient.class, RETURNS_DEEP_STUBS);
    var step2 = mock(EvaluateExpressionCommandStep2.class, RETURNS_DEEP_STUBS);
    var response = mock(EvaluateExpressionResponse.class);
    when(camundaClient.newEvaluateExpressionCommand().expression(any())).thenReturn(step2);
    when(step2.send().join()).thenReturn(response);
    when(response.getResult()).thenReturn("evaluated-by-cluster");

    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then
    assertThat(result.str).isEqualTo("evaluated-by-cluster");
    verify(step2).tenantId(eq("tenant-1"));
    verify(step2, never()).scopeKey(org.mockito.ArgumentMatchers.anyLong());
  }

  @Test
  void reportHealth_shouldLogErrorSeverityWhenStatusIsDown() {
    // given
    var definition = getInboundConnectorDefinition(Map.of());
    var health = Health.down();
    InboundConnectorContextImpl inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    inboundConnectorContext.reportHealth(health);

    // then
    var logs =
        activityLogRegistry.getLogs(ExecutableId.fromDeduplicationId(definition.deduplicationId()));
    assertThat(logs)
        .singleElement()
        .satisfies(log -> {
          assertThat(log.tag()).isEqualTo(ActivityLogTag.HEALTH);
          assertThat(log.healthChange()).isEqualTo(health);
          assertThat(log.severity()).isEqualTo(Severity.ERROR);
        });
  }

  @Test
  void bindProperties_shouldBindListFromClusterResult() {
    // given the cluster returns a List for a @FEEL List<String> field
    var definition =
        getInboundConnectorDefinition(Map.of("stringList", "=camunda.vars.env.RECIPIENTS"));
    var camundaClient =
        mockClusterEvaluations(
            Map.of("=camunda.vars.env.RECIPIENTS", List.of("alice", "bob", "carol")));

    var inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then
    assertThat(result.stringList).containsExactly("alice", "bob", "carol");
  }

  @Test
  void bindProperties_shouldBindMapFromClusterResult() {
    // given the cluster returns a Map for a @FEEL Map<String, String> field
    var definition =
        getInboundConnectorDefinition(Map.of("stringMap", "=camunda.vars.env.HEADERS"));
    var camundaClient =
        mockClusterEvaluations(
            Map.of(
                "=camunda.vars.env.HEADERS",
                Map.of("Authorization", "Bearer 123", "X-Tenant", "acme")));

    var inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then
    assertThat(result.stringMap)
        .containsEntry("Authorization", "Bearer 123")
        .containsEntry("X-Tenant", "acme");
  }

  @Test
  void bindProperties_shouldBindNullFromClusterResult() {
    // given the cluster returns null (e.g. optional cluster variable not set)
    var definition =
        getInboundConnectorDefinition(Map.of("str", "=camunda.vars.env.OPTIONAL_VALUE"));
    var expressionToResult = new HashMap<String, Object>();
    expressionToResult.put("=camunda.vars.env.OPTIONAL_VALUE", null);
    var camundaClient = mockClusterEvaluations(expressionToResult);

    var inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then
    assertThat(result.str).isNull();
  }

  @Test
  void bindProperties_shouldConvertIntegerResultsToLongList() {
    // given the cluster returns Integers but the target field is Map<String, List<Long>>
    var definition =
        getInboundConnectorDefinition(
            Map.of("mapWithNumberList", "=camunda.vars.env.RETRY_LIMITS"));
    var camundaClient =
        mockClusterEvaluations(
            Map.of("=camunda.vars.env.RETRY_LIMITS", Map.of("key", List.of(1, 2, 3))));

    var inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then Jackson widens the Integer elements to Long during binding
    assertThat(result.mapWithNumberList).containsEntry("key", List.of(1L, 2L, 3L));
  }

  @Test
  void bindProperties_shouldBindNestedObjectFromClusterResult() {
    // given the cluster returns a nested Map that should bind to a Map<String, InnerObject>
    var definition =
        getInboundConnectorDefinition(Map.of("stringObjectMap", "=camunda.vars.env.NESTED_CONFIG"));
    var camundaClient =
        mockClusterEvaluations(
            Map.of(
                "=camunda.vars.env.NESTED_CONFIG",
                Map.of("inner", Map.of("stringList", List.of("x", "y"), "bool", true))));

    var inboundConnectorContext =
        new InboundConnectorContextImpl(
            secretProvider,
            e -> {},
            null,
            definition,
            null,
            e -> {},
            mapper,
            activityLogRegistry,
            camundaClient);

    // when
    TestPropertiesClass result = inboundConnectorContext.bindProperties(TestPropertiesClass.class);

    // then the nested JSON-like structure is bound to the record-valued map entry
    assertThat(result.stringObjectMap)
        .containsEntry("inner", new InnerObject(List.of("x", "y"), true));
  }

  private TestPropertiesClass createTestClass() {
    TestPropertiesClass testClass = new TestPropertiesClass();
    testClass.setStringMap(Map.of("keyString", "valueString"));
    testClass.setStringMapMap(Map.of("keyString", Map.of("innerKeyString", "innerValueString")));
    testClass.setStringList(List.of("value1", "value2", "value3"));
    testClass.setNumberList(List.of(34, -45, 890, 0, -16785));
    testClass.setStringNumberList(List.of("34", "-45", "890", "0", "-16785"));
    testClass.setStr("foo");
    testClass.setBool(true);
    testClass.setMapWithNumberList(Map.of("key", List.of(43L, 0L, -123L)));
    var innerObject = new InnerObject(List.of("innerList"), true);
    testClass.setStringObjectMap(Map.of("innerObject", innerObject));
    testClass.setMapWithStringListWithNumbers(
        Map.of("key", List.of("34", "45", "890", "0", "16785")));
    return testClass;
  }

  public static class TestPropertiesClass {
    @FEEL private Map<String, String> stringMap;
    @FEEL private Map<String, Map<String, String>> stringMapMap;
    @FEEL private Map<String, InnerObject> stringObjectMap;
    @FEEL private List<String> stringList;
    @FEEL private List<Integer> numberList;
    @FEEL private List<String> stringNumberList;
    @FEEL private Map<String, List<Long>> mapWithNumberList;
    @FEEL private Map<String, List<String>> mapWithStringListWithNumbers;
    @FEEL private String str;
    @FEEL private boolean bool;

    public Map<String, String> getStringMap() {
      return stringMap;
    }

    public void setStringMap(final Map<String, String> stringMap) {
      this.stringMap = stringMap;
    }

    public void setStringMapMap(final Map<String, Map<String, String>> stringMapMap) {
      this.stringMapMap = stringMapMap;
    }

    public void setStringObjectMap(final Map<String, InnerObject> stringObjectMap) {
      this.stringObjectMap = stringObjectMap;
    }

    public void setStringList(final List<String> stringList) {
      this.stringList = stringList;
    }

    public void setNumberList(final List<Integer> numberList) {
      this.numberList = numberList;
    }

    public void setStringNumberList(final List<String> stringNumberList) {
      this.stringNumberList = stringNumberList;
    }

    public void setMapWithNumberList(final Map<String, List<Long>> mapWithNumberList) {
      this.mapWithNumberList = mapWithNumberList;
    }

    public Map<String, List<String>> getMapWithStringListWithNumbers() {
      return mapWithStringListWithNumbers;
    }

    public void setMapWithStringListWithNumbers(
        final Map<String, List<String>> mapWithStringListWithNumbers) {
      this.mapWithStringListWithNumbers = mapWithStringListWithNumbers;
    }

    public void setStr(final String str) {
      this.str = str;
    }

    public void setBool(final boolean bool) {
      this.bool = bool;
    }

    public record InnerObject(List<String> stringList, boolean bool) {}

    @Override
    public boolean equals(final Object o) {
      if (this == o) return true;
      if (o == null || getClass() != o.getClass()) return false;
      final TestPropertiesClass that = (TestPropertiesClass) o;
      return bool == that.bool
          && Objects.equals(stringMap, that.stringMap)
          && Objects.equals(stringMapMap, that.stringMapMap)
          && Objects.equals(stringObjectMap, that.stringObjectMap)
          && Objects.equals(stringList, that.stringList)
          && Objects.equals(numberList, that.numberList)
          && Objects.equals(stringNumberList, that.stringNumberList)
          && Objects.equals(mapWithNumberList, that.mapWithNumberList)
          && Objects.equals(mapWithStringListWithNumbers, that.mapWithStringListWithNumbers)
          && Objects.equals(str, that.str);
    }

    @Override
    public int hashCode() {
      return Objects.hash(
          stringMap,
          stringMapMap,
          stringObjectMap,
          stringList,
          numberList,
          stringNumberList,
          mapWithNumberList,
          mapWithStringListWithNumbers,
          str,
          bool);
    }

    @Override
    public String toString() {
      return "TestPropertiesClass{"
          + "stringMap="
          + stringMap
          + ", stringMapMap="
          + stringMapMap
          + ", stringObjectMap="
          + stringObjectMap
          + ", stringList="
          + stringList
          + ", numberList="
          + numberList
          + ", stringNumberList="
          + stringNumberList
          + ", mapWithNumberList="
          + mapWithNumberList
          + ", mapWithStringListWithNumbers="
          + mapWithStringListWithNumbers
          + ", str='"
          + str
          + "'"
          + ", bool="
          + bool
          + "}";
    }
  }
}
