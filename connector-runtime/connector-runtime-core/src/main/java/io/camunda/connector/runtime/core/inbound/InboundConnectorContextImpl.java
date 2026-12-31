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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.inbound.*;
import io.camunda.connector.api.inbound.CorrelationResult.Failure;
import io.camunda.connector.api.inbound.CorrelationResult.Failure.ActivationConditionNotMet;
import io.camunda.connector.api.inbound.CorrelationResult.Failure.InvalidInput;
import io.camunda.connector.api.inbound.CorrelationResult.Failure.Other;
import io.camunda.connector.api.inbound.CorrelationResult.Failure.ZeebeClientStatus;
import io.camunda.connector.api.inbound.CorrelationResult.Success;
import io.camunda.connector.api.inbound.CorrelationResult.Success.MessageAlreadyCorrelated;
import io.camunda.connector.api.inbound.CorrelationResult.Success.MessageCorrelated;
import io.camunda.connector.api.inbound.CorrelationResult.Success.MessagePublished;
import io.camunda.connector.api.inbound.CorrelationResult.Success.ProcessInstanceCreated;
import io.camunda.connector.api.inbound.CorrelationResult.Success.ProcessInstanceCreatedWithResult;
import io.camunda.connector.api.secret.SecretContext;
import io.camunda.connector.api.secret.SecretProvider;
import io.camunda.connector.api.validation.ValidationProvider;
import io.camunda.connector.feel.FeelEngineWrapperException;
import io.camunda.connector.feel.FeelExpressionEvaluator;
import io.camunda.connector.feel.FeelExpressionEvaluatorBuilder;
import io.camunda.connector.feel.jackson.FeelContextAwareObjectReader;
import io.camunda.connector.runtime.core.AbstractConnectorContext;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogEntry;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogWriter;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivitySource;
import io.camunda.connector.runtime.core.inbound.correlation.InboundCorrelationHandler;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails.ValidInboundConnectorDetails;
import io.camunda.connector.runtime.core.secret.SecretFailureDiagnostic;
import io.camunda.connector.runtime.core.secret.SecretFilter;
import io.camunda.connector.runtime.core.secret.SecretFilter.Secret;
import io.camunda.connector.runtime.core.secret.SecretHandler;
import io.camunda.connector.runtime.core.secret.SecretReferenceResolver;
import io.camunda.connector.runtime.core.secret.SecretResolvingResultProcessor;
import io.camunda.connector.runtime.core.secret.SecretUtil;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class InboundConnectorContextImpl extends AbstractConnectorContext
    implements InboundConnectorContext, InboundConnectorManagementContext {

  private final Logger LOG = LoggerFactory.getLogger(InboundConnectorContextImpl.class);
  private final FeelExpressionEvaluator evaluator;
  private final Map<String, Object> properties;
  private final InboundCorrelationHandler correlationHandler;
  private final ObjectMapper objectMapper;
  private final Consumer<Throwable> cancellationCallback;
  private final ActivityLogWriter activityLogWriter;
  private final DocumentFactory documentFactory;
  private final Long activationTimestamp;
  private final CamundaClient camundaClient;
  private final boolean secretFilterEnabled;
  private volatile ValidInboundConnectorDetails connectorDetails;
  private Health health = Health.unknown();
  private @Nullable Map<String, Object> propertiesWithSecrets;
  private volatile @Nullable List<String> reReadSecrets;
  private final Set<String> capturedSecretValues = ConcurrentHashMap.newKeySet();

  private static final String REDACTION_UNAVAILABLE_MESSAGE =
      "Message withheld: could not verify it does not contain a secret value";

  private static final Map<String, Object> WITHHELD_DATA =
      Map.of("withheld", "Data withheld: could not verify it does not contain a secret value");

  private static final String CIRCULAR_REFERENCE = "[circular reference]";

  public InboundConnectorContextImpl(
      SecretProvider secretProvider,
      ValidationProvider validationProvider,
      DocumentFactory documentFactory,
      ValidInboundConnectorDetails connectorDetails,
      InboundCorrelationHandler correlationHandler,
      Consumer<Throwable> cancellationCallback,
      ObjectMapper objectMapper,
      ActivityLogWriter activityLogWriter,
      CamundaClient camundaClient) {
    this(
        secretProvider,
        validationProvider,
        documentFactory,
        connectorDetails,
        correlationHandler,
        cancellationCallback,
        objectMapper,
        activityLogWriter,
        camundaClient,
        false);
  }

  /**
   * @param secretFilterEnabled when {@code true}, restricts secret resolution to the names declared
   *     by the deployed {@code zeebe:property} text each replacement runs over (#7730).
   */
  public InboundConnectorContextImpl(
      SecretProvider secretProvider,
      ValidationProvider validationProvider,
      DocumentFactory documentFactory,
      ValidInboundConnectorDetails connectorDetails,
      InboundCorrelationHandler correlationHandler,
      Consumer<Throwable> cancellationCallback,
      ObjectMapper objectMapper,
      ActivityLogWriter activityLogWriter,
      CamundaClient camundaClient,
      boolean secretFilterEnabled) {
    super(secretProvider, SecretFilter.allowAll(), validationProvider);
    this.secretFilterEnabled = secretFilterEnabled;
    this.documentFactory = documentFactory;
    this.correlationHandler = correlationHandler;
    this.connectorDetails = connectorDetails;
    this.properties =
        InboundPropertyHandler.readWrappedProperties(
            connectorDetails.rawPropertiesWithoutKeywords());
    this.objectMapper = objectMapper;
    this.cancellationCallback = cancellationCallback;
    this.activityLogWriter = activityLogWriter;
    this.activationTimestamp = System.currentTimeMillis();
    this.camundaClient = Objects.requireNonNull(camundaClient, "camundaClient must not be null");
    this.evaluator =
        FeelExpressionEvaluatorBuilder.camundaClient(camundaClient)
            .tenantId(connectorDetails.tenantId())
            .objectMapper(objectMapper)
            // inbound properties are often what incoming requests are checked against, so an
            // unresolved reference must fail the bind rather than become the accepted secret
            .resultProcessor(
                SecretResolvingResultProcessor.failingOnUnresolvedReferences(
                    new SecretReferenceResolver(camundaClient)))
            .build();
  }

  public InboundConnectorContextImpl(
      SecretProvider secretProvider,
      ValidationProvider validationProvider,
      ValidInboundConnectorDetails connectorDetails,
      InboundCorrelationHandler correlationHandler,
      Consumer<Throwable> cancellationCallback,
      ObjectMapper objectMapper,
      ActivityLogWriter logs,
      CamundaClient camundaClient) {
    this(
        secretProvider,
        validationProvider,
        new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE),
        connectorDetails,
        correlationHandler,
        cancellationCallback,
        objectMapper,
        logs,
        camundaClient);
  }

  /**
   * Resolved per call rather than once, because {@link #updateConnectorDetails} swaps the elements
   * of a live executable when a new process version is deployed.
   */
  @Override
  public SecretHandler getSecretHandler() {
    return secretHandler(connectorDetails.rawPropertiesWithoutKeywords());
  }

  /**
   * Scoped to the very text it is about to filter, so a name that text does not declare in a legacy
   * form is refused -- a name only a sibling element declares, or one a caller passes text of its
   * own for, would otherwise reach a secret this element's model never names.
   *
   * <p>Only the legacy forms count as declared: {@link SecretHandler#replaceSecrets} never resolves
   * the new {@code camunda.secrets.<name>} form, so a name appearing only in that form is not one
   * the legacy providers this allow-list gates were ever responsible for.
   */
  private SecretHandler secretHandler(Map<String, String> rawProperties) {
    if (!secretFilterEnabled) {
      return super.getSecretHandler();
    }
    return new SecretHandler(
        secretProvider, SecretFilter.allowOnly(declaredSecretNames(rawProperties)));
  }

  /**
   * Each secret paired with the field path its declaring property's (possibly dotted) key maps to
   * once {@link InboundPropertyHandler#readWrappedProperties} nests it — the same path a leaf
   * occupies when {@link SecretUtil#replaceSecrets} walks the wrapped property tree at resolution
   * time. Scoping by that path, rather than admitting every declared name everywhere via an
   * empty-path wildcard, keeps a secret declared under one field (e.g. {@code
   * authentication.token}) from also being allowed under an unrelated sibling field.
   */
  private List<Secret> declaredSecretNames(Map<String, String> rawProperties) {
    return rawProperties.entrySet().stream()
        .flatMap(entry ->
            SecretUtil.retrieveLegacySecretKeysInInput(entry.getValue()).stream()
                .map(name -> new Secret(name, Arrays.asList(entry.getKey().split("\\.")))))
        .distinct()
        .toList();
  }

  @Override
  public ActivationCheckResult canActivate(Object variables) {
    return correlationHandler.canActivate(connectorDetails.connectorElements(), variables);
  }

  @Override
  public CorrelationResult correlateWithResult(Object variables) {
    return this.correlateWithResultInternal(
        CorrelationRequest.builder().variables(variables).build());
  }

  @Override
  public CorrelationResult correlate(CorrelationRequest correlationRequest) {
    return this.correlateWithResultInternal(correlationRequest);
  }

  private CorrelationResult correlateWithResultInternal(CorrelationRequest correlationRequest) {
    var details = connectorDetails;
    try {
      var result = correlationHandler.correlate(details.connectorElements(), correlationRequest);
      logCorrelationResult(result);
      return attachElementBinder(details, result);
    } catch (ConnectorInputException connectorInputException) {
      return new CorrelationResult.Failure.InvalidInput(
          connectorInputException.getMessage(), connectorInputException);
    } catch (FeelEngineWrapperException feelEngineWrapperException) {
      log(activity ->
          activity
              .withSeverity(Severity.ERROR)
              .withMessage("Failed to evaluate FEEL expression", feelEngineWrapperException));
      return new CorrelationResult.Failure.Other(feelEngineWrapperException);
    } catch (Exception exception) {
      log(activity ->
          activity
              .withSeverity(Severity.ERROR)
              .withMessage("Failed to correlate inbound event", exception));
      LOG.error("Failed to correlate inbound event", exception);
      return new CorrelationResult.Failure.Other(exception);
    }
  }

  /**
   * Wraps the activated element of a successful correlation in a {@link BindableProcessElement} so
   * callers can resolve element-scoped properties via {@link
   * CorrelationResult.Success#bindProperties(Class)} using this context's secret + FEEL pipeline,
   * without handling raw property maps.
   */
  private CorrelationResult attachElementBinder(
      ValidInboundConnectorDetails details, CorrelationResult result) {
    if (!(result instanceof Success success)) {
      return result;
    }
    var element =
        new BindableProcessElement(
            success.activatedElement(),
            new BindableProcessElement.PropertyBinder() {
              @Override
              public <T> T bind(Map<String, String> rawProperties, Class<T> type) {
                return bindElementProperties(details, rawProperties, type);
              }
            });
    return switch (success) {
      case ProcessInstanceCreated s ->
          new ProcessInstanceCreated(element, s.processInstanceKey(), s.tenantId());
      case ProcessInstanceCreatedWithResult s ->
          new ProcessInstanceCreatedWithResult(
              element, s.processInstanceKey(), s.tenantId(), s.variables());
      case MessagePublished s ->
          new MessagePublished(element, s.messageKey(), s.tenantId(), s.correlationKey());
      case MessageCorrelated s ->
          new MessageCorrelated(
              element, s.processInstanceKey(), s.messageKey(), s.tenantId(), s.correlationKey());
      case MessageAlreadyCorrelated s -> new MessageAlreadyCorrelated(element);
    };
  }

  private void logCorrelationResult(CorrelationResult correlationResult) {
    switch (correlationResult) {
      case Success success:
        logCorrelationSuccess(success);
        break;
      case Failure failure:
        logCorrelationFailure(failure);
        break;
    }
  }

  private void logCorrelationSuccess(Success success) {
    switch (success) {
      case ProcessInstanceCreated processInstanceCreated:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.INFO)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Process instance created")
                .withData(
                    Map.of("processInstanceKey", processInstanceCreated.processInstanceKey())));
        break;
      case MessagePublished messagePublished:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.INFO)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Message published")
                .withData(
                    Map.of(
                        "messageKey",
                        messagePublished.messageKey(),
                        "correlationKey",
                        redactMessage(messagePublished.correlationKey()))));
        break;
      case MessageAlreadyCorrelated ignored:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.INFO)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Message already correlated"));
        break;
      case Success.MessageCorrelated messageCorrelated:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.INFO)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Message correlated to process instance")
                .withData(
                    Map.of(
                        "processInstanceKey",
                        messageCorrelated.processInstanceKey(),
                        "messageKey",
                        messageCorrelated.messageKey(),
                        "correlationKey",
                        redactMessage(messageCorrelated.correlationKey()))));

        break;
      case Success.ProcessInstanceCreatedWithResult processInstanceCreatedWithResult:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.INFO)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Process instance created with result")
                .withData(
                    Map.of(
                        "processInstanceKey",
                        processInstanceCreatedWithResult.processInstanceKey())));

        break;
    }
  }

  private void logCorrelationFailure(Failure failure) {
    switch (failure) {
      case ActivationConditionNotMet ignored:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.WARNING)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Activation condition not met"));
        break;
      case InvalidInput ignored:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.ERROR)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Invalid input: " + failure.message()));
        break;
      case ZeebeClientStatus ignored:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.ERROR)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Zeebe client status error: " + failure.message()));
        break;
      case Other ignored:
        logRuntime(activity ->
            activity
                .withSeverity(Severity.ERROR)
                .withTag(ActivityLogTag.CORRELATION)
                .withMessage("Other error: " + failure.message()));
        break;
    }
  }

  @Override
  public void cancel(Throwable exception) {
    try {
      cancellationCallback.accept(exception);
    } catch (Throwable e) {
      LOG.error("Failed to deliver the cancellation signal to the runtime", e);
    }
  }

  @Override
  public Map<String, Object> getProperties() {
    return getPropertiesWithSecrets(properties);
  }

  @Override
  public <T> T bindProperties(Class<T> cls) {
    try {
      var propertiesJson = objectMapper.valueToTree(getPropertiesWithSecrets(properties));
      var result =
          FeelContextAwareObjectReader.of(objectMapper)
              .withEvaluator(evaluator)
              .withAttribute(DocumentFactory.PHYSICAL_TENANT_ID_ATTRIBUTE, physicalTenantId())
              .readValue(propertiesJson, cls);
      getValidationProvider().validate(result);
      return result;
    } catch (IOException | FeelEngineWrapperException e) {
      throw new RuntimeException(
          withSecretDiagnostic(
              "Failed to bind process instance properties to "
                  + cls.getName()
                  + " using FEEL evaluation/deserialization"
                  + " (tenantId="
                  + connectorDetails.tenantId()
                  + ")",
              e),
          e);
    }
  }

  private <T> T bindElementProperties(
      ValidInboundConnectorDetails details, Map<String, String> rawProperties, Class<T> cls) {
    var handler = secretHandler(rawProperties);
    try {
      var wrapped = InboundPropertyHandler.readWrappedProperties(rawProperties);
      Map<String, Object> withSecrets;
      try {
        withSecrets =
            InboundPropertyHandler.getPropertiesWithSecrets(
                handler,
                objectMapper,
                wrapped,
                new SecretContext(
                    details.tenantId(), details.processDefinitionId(), physicalTenantId()));
      } finally {
        capturedSecretValues.addAll(handler.getResolvedValues());
      }
      var propertiesJson = objectMapper.valueToTree(withSecrets);
      var result =
          FeelContextAwareObjectReader.of(objectMapper)
              .withEvaluator(evaluator)
              .withAttribute(DocumentFactory.PHYSICAL_TENANT_ID_ATTRIBUTE, physicalTenantId())
              .readValue(propertiesJson, cls);
      getValidationProvider().validate(result);
      return result;
    } catch (IOException | FeelEngineWrapperException e) {
      throw new RuntimeException(
          withSecretDiagnostic(
              "Failed to bind element properties to "
                  + cls.getName()
                  + " using FEEL evaluation/deserialization (tenantId="
                  + connectorDetails.tenantId()
                  + ")",
              e),
          e);
    }
  }

  /**
   * Appends the reason a secret could not be used, when the failure carries one the runtime wrote
   * itself. The activation health only shows the top-level message, and without this it would say
   * that binding failed but not which secret reference to fix.
   */
  private static String withSecretDiagnostic(String message, Throwable failure) {
    var cause = failure;
    for (int depth = 0; cause != null && depth < 16; depth++) {
      if (cause instanceof SecretFailureDiagnostic diagnostic) {
        return message + ": " + diagnostic.publishableMessage();
      }
      cause = cause.getCause();
    }
    return message;
  }

  /**
   * The physical tenant (Zeebe cluster/"engine") this connector's element is deployed against, or
   * {@code null} if this context has no elements (shouldn't normally happen, but mirrors {@link
   * #getDefinition()}'s own guard) — set as a Jackson reader attribute in {@link #bindProperties}/
   * {@link #bindElementProperties} so {@code DocumentDeserializer} can resolve {@code Document}-
   * typed fields against the correct physical tenant's document store.
   */
  private @Nullable String physicalTenantId() {
    var elements = connectorDetails.connectorElements();
    return elements.isEmpty() ? null : elements.getFirst().physicalTenantId();
  }

  @Override
  public InboundConnectorDefinition getDefinition() {
    var elements = connectorDetails.connectorElements();
    return new InboundConnectorDefinition(
        connectorDetails.type(),
        connectorDetails.tenantId(),
        connectorDetails.deduplicationId(),
        elements.stream().map(InboundConnectorElement::element).collect(Collectors.toList()),
        physicalTenantId());
  }

  @Override
  public void reportHealth(Health health) {
    if (health == null) {
      throw new IllegalArgumentException("Health must not be null");
    }
    var masked = redactHealth(health);
    if (!isWithheld(masked) && masked.equals(this.health)) {
      return;
    }
    var activityLog =
        Activity.newBuilder()
            .withTag(ActivityLogTag.HEALTH)
            // masked again as a whole: formatting the details can join a masked key and value
            // into a secret (a key "a" and value "b" print as "a=b"), and an object's toString()
            // can differ from the JSON form its details were masked as
            .withMessage(
                redactMessage(
                    String.format(
                        "Health status changed to %s, details: %s",
                        masked.getStatus(), masked.getDetails())))
            .withSeverity(masked.getStatus() == Health.Status.UP ? Severity.INFO : Severity.ERROR)
            .andReportHealth(masked)
            .build();
    // append the activity log to store the health status change history
    activityLogWriter.log(
        new ActivityLogEntry(
            ExecutableId.fromDeduplicationId(connectorDetails.deduplicationId()),
            ActivitySource.CONNECTOR,
            activityLog));
    this.health = masked;
  }

  @Override
  public Health getHealth() {
    return health;
  }

  @Override
  public void log(Activity log) {
    var masked = redact(log);
    if (masked.healthChange() != null) {
      this.health = masked.healthChange();
    }
    activityLogWriter.log(
        new ActivityLogEntry(
            ExecutableId.fromDeduplicationId(connectorDetails.deduplicationId()),
            ActivitySource.CONNECTOR,
            masked));
  }

  @Override
  public void log(Consumer<ActivityBuilder> activityBuilderConsumer) {
    if (activityBuilderConsumer == null) {
      throw new IllegalArgumentException("Activity builder consumer cannot be null");
    }
    var builder = Activity.newBuilder();
    activityBuilderConsumer.accept(builder);
    log(builder.build());
  }

  private void logRuntime(Consumer<ActivityBuilder> activityBuilderConsumer) {
    var builder = Activity.newBuilder();
    activityBuilderConsumer.accept(builder);
    activityLogWriter.log(
        new ActivityLogEntry(
            ExecutableId.fromDeduplicationId(connectorDetails.deduplicationId()),
            ActivitySource.RUNTIME,
            redact(builder.build())));
  }

  // captures are only ever unioned into a successful, complete re-read, never a substitute for one
  private @Nullable List<String> secretValuesForRedaction() {
    var reRead = reReadSecretValues();
    if (reRead == null) {
      return null;
    }
    if (capturedSecretValues.isEmpty()) {
      return reRead;
    }
    var union = new ArrayList<>(reRead);
    union.addAll(capturedSecretValues);
    return union;
  }

  private @Nullable List<String> reReadSecretValues() {
    var cached = reReadSecrets;
    if (cached != null) {
      return cached;
    }
    var values = fetchSecretValuesForRedaction();
    if (values != null) {
      reReadSecrets = values;
    }
    return values;
  }

  // legacy names across every grouped element, not just this context's representative one
  private @Nullable List<String> fetchSecretValuesForRedaction() {
    var names =
        connectorDetails.connectorElements().stream()
            .flatMap(element -> element.rawProperties().values().stream())
            .flatMap(value -> SecretUtil.retrieveLegacySecretKeysInInput(value).stream())
            .distinct()
            .toList();
    if (names.isEmpty()) {
      return List.of();
    }
    try {
      var values = secretProvider.fetchAll(names, redactionSecretContext());
      // fewer values than names means a partial read, treated the same as a failed one
      if (values.size() < names.size()) {
        return null;
      }
      // JSON carries a secret's escaped form where it differs from the raw value, as SecretHandler
      // records for a bound secret
      return values.stream()
          .flatMap(value -> Stream.of(value, SecretUtil.jsonEscape(value)))
          .distinct()
          .toList();
    } catch (Exception e) {
      LOG.warn("Could not fetch secret values to redact activity log: {}", e.getClass().getName());
      return null;
    }
  }

  private SecretContext redactionSecretContext() {
    return new SecretContext(
        connectorDetails.tenantId(), connectorDetails.processDefinitionId(), physicalTenantId());
  }

  private @Nullable String redactMessage(@Nullable String message) {
    if (message == null) {
      return null;
    }
    var secrets = secretValuesForRedaction();
    return secrets == null
        ? REDACTION_UNAVAILABLE_MESSAGE
        : SecretUtil.hideSecretsFromMessage(message, secrets);
  }

  // an unmaskable health can't be verified as a repeat either, so it must never be deduped away
  private static boolean isWithheld(Health health) {
    return (health.getError() != null
            && REDACTION_UNAVAILABLE_MESSAGE.equals(health.getError().message()))
        || WITHHELD_DATA.equals(health.getDetails());
  }

  private @Nullable Health redactHealth(@Nullable Health health) {
    if (health == null) {
      return null;
    }
    var redacted = health;
    var error = health.getError();
    if (error != null) {
      redacted =
          redacted.withError(
              new Health.Error(redactMessage(error.code()), redactMessage(error.message())));
    }
    var details = health.getDetails();
    if (details != null) {
      redacted = redacted.withDetails(redactData(details));
    }
    return redacted;
  }

  private Activity redact(Activity activity) {
    return new Activity(
        activity.severity(),
        activity.tag(),
        activity.timestamp(),
        redactMessage(activity.message()),
        redactData(activity.data()),
        redactHealth(activity.healthChange()));
  }

  // structured health details and activity data, masked the same way as messages
  private @Nullable Map<String, Object> redactData(@Nullable Map<String, Object> data) {
    if (data == null) {
      return null;
    }
    if (data.isEmpty()) {
      // not the caller's map, which it could fill after reporting
      return Map.of();
    }
    var secrets = secretValuesForRedaction();
    if (secrets == null) {
      return WITHHELD_DATA;
    }
    if (secrets.isEmpty()) {
      return data;
    }
    // the data is user-supplied, so a container may contain itself
    Set<Object> enclosing = Collections.newSetFromMap(new IdentityHashMap<>());
    enclosing.add(data);
    var redacted = new LinkedHashMap<String, Object>();
    data.forEach((key, value) ->
        redacted.put(
            SecretUtil.hideSecretsFromMessage(key, secrets),
            redactValue(value, secrets, enclosing)));
    // a key and its value, or a map used as a key, can print a secret together that no part shows
    // alone (a key "a" and value "b" print as "a=b"); the activity log line renders the data with
    // toString(), and so does JSON for a map key, so data whose rendering still shows one is
    // withheld. The endpoints publish the data as JSON, which can show a secret that toString()
    // doesn't (a list ["a","b"] prints as [a, b]), so data whose JSON shows one, or that can't be
    // written as JSON, is withheld too
    var shown = String.valueOf(redacted);
    if (!SecretUtil.hideSecretsFromMessage(shown, secrets).equals(shown)
        || !jsonShowsNoSecret(redacted, secrets)) {
      return WITHHELD_DATA;
    }
    return redacted;
  }

  private boolean jsonShowsNoSecret(Map<String, Object> data, List<String> secrets) {
    try {
      var json = objectMapper.writeValueAsString(data);
      return SecretUtil.hideSecretsFromMessage(json, secrets).equals(json);
    } catch (JsonProcessingException e) {
      return false;
    }
  }

  /**
   * Masks every secret in a value that is published as JSON.
   *
   * <p>Strings keep their type, and so do numbers and booleans whose JSON form shows no secret; one
   * that shows a secret, such as a numeric PIN, is published as its masked string form. An enum is
   * published as its masked JSON form, as a string: its name, or the value of a {@code @JsonValue}
   * method. Maps, collections and object arrays are copied with each key and element masked. Any
   * other value, such as a bean or a {@code char[]}, is published as its masked string form: its
   * JSON form could carry a secret that its string form doesn't show, for example from a getter. A
   * container that contains itself is replaced by {@link #CIRCULAR_REFERENCE} where it repeats.
   */
  private @Nullable Object redactValue(
      @Nullable Object value, List<String> secrets, Set<Object> enclosing) {
    return switch (value) {
      case null -> null;
      case Number number -> {
        var published = String.valueOf(number);
        yield keepUnlessSecret(immutableNumber(number, published), published, secrets);
      }
      case Boolean bool -> keepUnlessSecret(bool, String.valueOf(bool), secrets);
      case Enum<?> constant -> SecretUtil.hideSecretsFromMessage(enumJson(constant), secrets);
      case String text -> SecretUtil.hideSecretsFromMessage(text, secrets);
      case char[] chars -> SecretUtil.hideSecretsFromMessage(new String(chars), secrets);
      case Map<?, ?> map -> {
        if (!enclosing.add(map)) {
          yield CIRCULAR_REFERENCE;
        }
        try {
          var redacted = new LinkedHashMap<Object, Object>();
          map.forEach((key, nested) ->
              redacted.put(
                  redactValue(key, secrets, enclosing), redactValue(nested, secrets, enclosing)));
          yield redacted;
        } finally {
          enclosing.remove(map);
        }
      }
      case Collection<?> collection -> redactElements(collection, collection, secrets, enclosing);
      case Object[] array -> redactElements(array, Arrays.asList(array), secrets, enclosing);
      default -> SecretUtil.hideSecretsFromMessage(String.valueOf(value), secrets);
    };
  }

  // the number types whose value can't change after it was checked
  private static final Set<Class<?>> IMMUTABLE_NUMBERS =
      Set.of(
          Byte.class,
          Short.class,
          Integer.class,
          Long.class,
          Float.class,
          Double.class,
          BigInteger.class,
          BigDecimal.class);

  // a mutable number, such as an AtomicLong, is replaced by the value that was checked, so the
  // caller changing it after reporting can't change what is kept
  private static Object immutableNumber(Number number, String published) {
    if (IMMUTABLE_NUMBERS.contains(number.getClass())) {
      return number;
    }
    try {
      return new BigDecimal(published);
    } catch (NumberFormatException e) {
      return published;
    }
  }

  // the JSON form of a number, boolean or enum is its string form, or an enum's name
  private static Object keepUnlessSecret(Object value, String published, List<String> secrets) {
    var masked = SecretUtil.hideSecretsFromMessage(published, secrets);
    return masked.equals(published) ? value : masked;
  }

  // what the JSON endpoints publish for an enum: its name, or the value of a @JsonValue method
  private String enumJson(Enum<?> constant) {
    try {
      JsonNode json = objectMapper.valueToTree(constant);
      return json.isTextual() ? json.textValue() : json.toString();
    } catch (IllegalArgumentException e) {
      return constant.name();
    }
  }

  // the container is tracked by identity, since an array's list view is a new object each time
  private Object redactElements(
      Object container, Collection<?> elements, List<String> secrets, Set<Object> enclosing) {
    if (!enclosing.add(container)) {
      return CIRCULAR_REFERENCE;
    }
    try {
      var redacted = new ArrayList<@Nullable Object>(elements.size());
      elements.forEach(nested -> redacted.add(redactValue(nested, secrets, enclosing)));
      return redacted;
    } finally {
      enclosing.remove(container);
    }
  }

  @Override
  public List<InboundConnectorElement> connectorElements() {
    return connectorDetails.connectorElements();
  }

  @Override
  public Long getActivationTimestamp() {
    return activationTimestamp;
  }

  private Map<String, Object> getPropertiesWithSecrets(Map<String, Object> properties) {
    if (propertiesWithSecrets == null) {
      var handler = getSecretHandler();
      try {
        propertiesWithSecrets =
            InboundPropertyHandler.getPropertiesWithSecrets(
                handler,
                objectMapper,
                properties,
                new SecretContext(
                    connectorDetails.tenantId(),
                    connectorDetails.processDefinitionId(),
                    physicalTenantId()));
      } finally {
        capturedSecretValues.addAll(handler.getResolvedValues());
      }
    }
    return propertiesWithSecrets;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    InboundConnectorContextImpl that = (InboundConnectorContextImpl) o;
    return Objects.equals(connectorDetails, that.connectorDetails);
  }

  @Override
  public int hashCode() {
    return Objects.hash(connectorDetails);
  }

  @Override
  public String toString() {
    return "InboundConnectorContextImpl{" + "connectorDetails=" + connectorDetails + '}';
  }

  @Override
  public Document resolve(DocumentReference reference) {
    return documentFactory.resolve(reference);
  }

  @Override
  public Document create(DocumentCreationRequest request) {
    return documentFactory.create(request.withPhysicalTenantIdIfAbsent(physicalTenantId()));
  }

  @Override
  public void updateConnectorDetails(ValidInboundConnectorDetails newDetails) {
    // this is more of a sanity check, should never happen as long as runtime checks properties
    connectorDetails =
        connectorDetails
            .checkCompatibility(newDetails)
            .fold(
                errors -> {
                  throw new IllegalArgumentException(
                      "New InboundConnectorDetails are not compatible with the existing ones. Issues: "
                          + String.join(", ", errors));
                },
                compatible -> compatible);
    reReadSecrets = null;
    logRuntime(builder ->
        builder
            .withTag(ActivityLogTag.LIFECYCLE)
            .withSeverity(Severity.INFO)
            .withMessage("Updated configuration due to new process version deployment"));
  }
}
