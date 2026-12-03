/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.inbound.webhook;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AGENT_CARD_HOST_MISMATCH;
import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AUTHENTICATION_REJECTED;
import static io.camunda.connector.inbound.signature.HMACSwitchCustomerChoice.enabled;

import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientConfig;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientListener;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotification;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotification.ArtifactUpdateNotification;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotification.MessageNotification;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotification.StatusUpdateNotification;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotification.TaskNotification;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotificationParser;
import io.camunda.connector.agenticai.a2a.client.inbound.webhook.model.A2aWebhookProperties;
import io.camunda.connector.agenticai.a2a.client.inbound.webhook.model.A2aWebhookProperties.A2aWebhookPropertiesWrapper;
import io.camunda.connector.agenticai.a2a.client.inbound.webhook.model.A2aWebhookResult;
import io.camunda.connector.api.annotation.InboundConnector;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.inbound.Health;
import io.camunda.connector.api.inbound.InboundConnectorContext;
import io.camunda.connector.api.inbound.Severity;
import io.camunda.connector.api.inbound.webhook.MappedHttpRequest;
import io.camunda.connector.api.inbound.webhook.WebhookConnectorException;
import io.camunda.connector.api.inbound.webhook.WebhookConnectorExecutable;
import io.camunda.connector.api.inbound.webhook.WebhookProcessingPayload;
import io.camunda.connector.api.inbound.webhook.WebhookResult;
import io.camunda.connector.generator.java.annotation.BpmnType;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.generator.java.annotation.ElementTemplate.ConnectorElementType;
import io.camunda.connector.generator.java.annotation.ElementTemplate.PropertyGroup;
import io.camunda.connector.inbound.authorization.AuthorizationResult.Failure;
import io.camunda.connector.inbound.authorization.WebhookAuthorizationHandler;
import io.camunda.connector.inbound.model.HMACScope;
import io.camunda.connector.inbound.model.WebhookAuthorization;
import io.camunda.connector.inbound.signature.HMACVerifier;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@ElementTemplate(
    id = "io.camunda.connectors.agenticai.a2a.client.webhook.v0",
    version = 2,
    name = "A2A Client Webhook Connector",
    description =
        "Agent-to-Agent (A2A) webhook inbound connector that can be used to receive callbacks from remote A2A servers.",
    documentationRef =
        "https://docs.camunda.io/docs/8.10/components/early-access/alpha/a2a-client/a2a-client-webhook-connector/",
    icon = "a2a-client.svg",
    engineVersion = "^8.9",
    category = @ElementTemplate.Category(id = "aiTools", name = "AI Tools"),
    inputDataClass = A2aWebhookPropertiesWrapper.class,
    defaultResultExpression = "={response: request.body}",
    propertyGroups = {
      @PropertyGroup(id = "endpoint", label = "Webhook configuration"),
      @PropertyGroup(id = "clientResponse", label = "Client Response"),
      @PropertyGroup(
          id = "connection",
          label = "Remote agent",
          tooltip =
              "Where the webhook loads the full task when a push has only a status. The webhook needs the server URL for this."),
      @PropertyGroup(
          id = "authentication",
          label = "Authentication",
          tooltip = "How the webhook authenticates when it loads the task from the remote agent."),
      @PropertyGroup(id = "agentCard", label = "Agent card", openByDefault = false),
      @PropertyGroup(id = "hmac", label = "HMAC verification"),
      @PropertyGroup(
          id = "authorization",
          label = "Authorization",
          tooltip =
              "With the type None, the webhook accepts only the credentials that the runtime derives from the Webhook ID, when the webhook secret of the runtime is set. Select another type to use your own credentials.")
    },
    elementTypes = {
      @ConnectorElementType(
          appliesTo = {BpmnType.INTERMEDIATE_THROW_EVENT, BpmnType.INTERMEDIATE_CATCH_EVENT},
          elementType = BpmnType.INTERMEDIATE_CATCH_EVENT,
          templateIdOverride = "io.camunda.connectors.agenticai.a2a.client.webhook.intermediate.v0",
          templateNameOverride = "A2A Client Webhook Intermediate Catch Event Connector"),
      @ConnectorElementType(
          appliesTo = BpmnType.RECEIVE_TASK,
          elementType = BpmnType.RECEIVE_TASK,
          templateIdOverride = "io.camunda.connectors.agenticai.a2a.client.webhook.receive.v0",
          templateNameOverride = "A2A Client Webhook Receive Task Connector"),
    })
@InboundConnector(name = "A2A Webhook Connector", type = "io.camunda.agenticai:a2aclient:webhook:1")
public class A2aClientWebhookExecutable implements WebhookConnectorExecutable {

  private static final Logger LOGGER = LoggerFactory.getLogger(A2aClientWebhookExecutable.class);

  private static final Set<String> PERMANENT_ERROR_CODES =
      Set.of(
          ERROR_CODE_A2A_CLIENT_AGENT_CARD_HOST_MISMATCH,
          ERROR_CODE_A2A_CLIENT_AUTHENTICATION_REJECTED);
  private static final int TASK_LOAD_ATTEMPTS = 3;
  private static final long TASK_LOAD_BACKOFF_MILLIS = 100;
  private static final int TASK_LOAD_HISTORY_LENGTH = 3;

  /** Marks a task that the webhook could not load, so a process can branch on it. */
  public static final String ARTIFACTS_MISSING_KEY = "artifactsMissing";

  private final A2aTaskNotificationParser taskNotificationParser;
  private final A2aAgentCardFetcher agentCardFetcher;
  private final A2aSdkClientFactory clientFactory;
  private final A2aWebhookCallbackSettings callbackSettings;

  @Nullable private A2aWebhookProperties props;
  @Nullable private WebhookAuthorizationHandler<?> authChecker;
  @Nullable private InboundConnectorContext context;
  @Nullable private HMACVerifier hmacVerifier;

  public A2aClientWebhookExecutable(
      A2aTaskNotificationParser taskNotificationParser,
      A2aAgentCardFetcher agentCardFetcher,
      A2aSdkClientFactory clientFactory) {
    this(
        taskNotificationParser,
        agentCardFetcher,
        clientFactory,
        A2aWebhookCallbackSettings.unconfigured());
  }

  public A2aClientWebhookExecutable(
      A2aTaskNotificationParser taskNotificationParser,
      A2aAgentCardFetcher agentCardFetcher,
      A2aSdkClientFactory clientFactory,
      A2aWebhookCallbackSettings callbackSettings) {
    this.taskNotificationParser = taskNotificationParser;
    this.agentCardFetcher = agentCardFetcher;
    this.clientFactory = clientFactory;
    this.callbackSettings = callbackSettings;
  }

  @Override
  public void activate(InboundConnectorContext context) {
    this.context = context;
    var wrappedProps = context.bindProperties(A2aWebhookPropertiesWrapper.class);
    props = new A2aWebhookProperties(wrappedProps);
    rejectInvalidHmacTimestampHeader(props);
    rejectInvalidHmacTolerance(props);
    rejectUnsupportedHmacScopeCombination(props);
    authChecker = WebhookAuthorizationHandler.getHandlerForAuth(effectiveAuthorization(props));
    hmacVerifier =
        new HMACVerifier(
            props.hmacScopes(),
            props.hmacHeader(),
            props.hmacSecret(),
            props.hmacAlgorithm(),
            props.hmacTimestampHeader(),
            props.hmacTolerance());
    context.reportHealth(Health.up());
  }

  /**
   * With the authorization type None and a runtime webhook secret, the webhook accepts only the
   * credentials that the outbound connector derived from the same secret and the Webhook ID. An
   * explicit authorization type of the modeler wins.
   */
  private WebhookAuthorization effectiveAuthorization(A2aWebhookProperties properties) {
    if (properties.auth() instanceof WebhookAuthorization.None && callbackSettings.hasSecret()) {
      final var credentials = callbackSettings.credentialsFor(properties.context());
      return new WebhookAuthorization.BasicAuth(credentials.username(), credentials.password());
    }
    return properties.auth();
  }

  /**
   * Fails webhook deployment (activation) when HMAC authentication is enabled with the {@code
   * timestamp} scope but its header is missing or matches the signature header. Neither
   * configuration can pass verification, so they are rejected at deploy time rather than on every
   * request.
   */
  private static void rejectInvalidHmacTimestampHeader(A2aWebhookProperties props) {
    boolean timestampScopeSelected =
        Arrays.asList(props.hmacScopes()).contains(HMACScope.TIMESTAMP);
    if (!enabled.equals(props.shouldValidateHmac()) || !timestampScopeSelected) {
      return;
    }
    String timestampHeader = props.hmacTimestampHeader();
    if (timestampHeader == null || timestampHeader.isBlank()) {
      throw new ConnectorInputException(
          "HMAC scope 'timestamp' is selected but 'hmacTimestampHeader' is not configured. "
              + "Set 'hmacTimestampHeader' to the name of the header carrying the request timestamp.");
    }
    if (timestampHeader.equalsIgnoreCase(props.hmacHeader())) {
      throw new ConnectorInputException(
          "HMAC property 'hmacTimestampHeader' must be different from 'hmacHeader'.");
    }
  }

  /**
   * Fails webhook deployment (activation) when the {@code timestamp} scope is selected and {@code
   * hmacTolerance} is not a positive ISO-8601 duration. Gated on the {@code timestamp} scope,
   * matching {@link #rejectInvalidHmacTimestampHeader}: the property is hidden and irrelevant
   * otherwise, so a leftover invalid value from a previous configuration (e.g. after switching
   * scopes back to {@code body}) must not block activation.
   *
   * <p>The {@code @Pattern} constraint on the property is never evaluated at runtime — {@code
   * bindProperties} validates {@link A2aWebhookPropertiesWrapper}, whose {@code inbound} component
   * isn't annotated {@code @Valid}, so Jakarta Validation doesn't cascade into the nested {@link
   * A2aWebhookProperties} record. Enforced here explicitly instead of adding that cascade, to avoid
   * retroactively activating validation for the record's other, pre-existing constraints as an
   * unrelated side effect.
   */
  private static void rejectInvalidHmacTolerance(A2aWebhookProperties props) {
    boolean timestampScopeSelected =
        Arrays.asList(props.hmacScopes()).contains(HMACScope.TIMESTAMP);
    if (!enabled.equals(props.shouldValidateHmac()) || !timestampScopeSelected) {
      return;
    }
    String tolerance = props.hmacTolerance();
    if (tolerance == null || tolerance.isBlank()) {
      return;
    }
    Duration parsed;
    try {
      parsed = Duration.parse(tolerance);
    } catch (DateTimeParseException e) {
      throw new ConnectorInputException(
          "HMAC property 'hmacTolerance' must be an ISO-8601 duration, but was " + tolerance);
    }
    if (!parsed.isPositive()) {
      throw new ConnectorInputException(
          "HMAC property 'hmacTolerance' must be a positive duration, but was " + tolerance);
    }
    if (!parsed.truncatedTo(ChronoUnit.SECONDS).equals(parsed)) {
      throw new ConnectorInputException(
          "HMAC property 'hmacTolerance' must be a whole-second duration, but was " + tolerance);
    }
  }

  /**
   * Fails webhook deployment (activation) when HMAC is enabled and the configured {@code
   * hmacScopes} — after stripping {@code timestamp}, which isn't itself signable — reduce to a
   * combination {@link HMACVerifier} doesn't support (e.g. {@code [timestamp, url]} strips down to
   * {@code [url]} alone). Gated on HMAC being enabled: {@link HMACVerifier} is constructed
   * unconditionally below regardless of {@code shouldValidateHmac}, so this check must be too, or a
   * deployment with HMAC disabled could fail activation over a scope combination that will never
   * actually be evaluated.
   */
  private static void rejectUnsupportedHmacScopeCombination(A2aWebhookProperties props) {
    if (enabled.equals(props.shouldValidateHmac())) {
      HMACVerifier.rejectUnsupportedScopeCombination(props.hmacScopes());
    }
  }

  @Override
  public WebhookResult triggerWebhook(WebhookProcessingPayload payload) {
    if (props == null || authChecker == null || context == null || hmacVerifier == null) {
      // activate() aborted partway (e.g. a JWT webhook missing the now-required issuer/audience)
      // before setting one of these fields. Reject cleanly instead of letting
      // Objects.requireNonNull throw a NullPointerException that reaches the caller as an
      // empty-body 500 - see HttpWebhookExecutable#authenticate for the shared rationale.
      throw new WebhookConnectorException(503, "This webhook is not active.");
    }
    final var activeProps = props;
    final var activeAuthChecker = authChecker;
    final var activeContext = context;
    final var activeHmacVerifier = hmacVerifier;

    LOGGER.debug("Triggered A2A webhook with context {}", activeProps.context());

    verifyHmac(payload, activeProps, activeHmacVerifier);

    final var authResult = activeAuthChecker.checkAuthorization(payload);
    if (authResult instanceof Failure failureResult) {
      throw failureResult.toException();
    }

    final var mappedRequest = mapRequest(payload, activeContext, activeProps);
    return new A2aWebhookResult(mappedRequest);
  }

  private MappedHttpRequest mapRequest(
      WebhookProcessingPayload payload, InboundConnectorContext ctx, A2aWebhookProperties active) {
    final A2aTaskNotification notification;
    try {
      notification = taskNotificationParser.parse(payload.rawBody());
    } catch (IllegalArgumentException e) {
      ctx.log(activity ->
          activity
              .withSeverity(Severity.ERROR)
              .withTag("a2a-webhook-request")
              .withMessage("Error deserializing A2A Webhook payload", e));
      throw new RuntimeException(e);
    }

    final Object body =
        switch (notification) {
          case TaskNotification taskNotification -> taskNotification.task();
          case MessageNotification messageNotification -> messageNotification.message();
          case StatusUpdateNotification statusUpdate -> taskForStatusUpdate(statusUpdate, active);
          // acknowledged and dropped: the working state never matches the activation condition
          case ArtifactUpdateNotification artifactUpdate ->
              statusOnlyTask(
                  artifactUpdate.taskId(),
                  artifactUpdate.contextId(),
                  A2aTaskStatus.builder().state(A2aTaskStatus.TaskState.WORKING).build());
        };
    return new MappedHttpRequest(body, payload.headers(), payload.params());
  }

  /**
   * A final or interrupted status update holds no artifacts, so the webhook loads the full task
   * from the remote agent. The status gets the marker {@value #ARTIFACTS_MISSING_KEY} when the
   * webhook has no server URL, or when it cannot load the task after bounded retries. A wrong
   * configuration (a card host that differs from the server URL, or rejected credentials) fails the
   * push and is not retried.
   */
  private A2aTask taskForStatusUpdate(
      StatusUpdateNotification update, A2aWebhookProperties active) {
    final var statusOnly = statusOnlyTask(update.taskId(), update.contextId(), update.status());
    if (update.status().state().isSubmittedOrWorking()) {
      return statusOnly;
    }
    if (active.connection() == null) {
      return statusOnly.withMetadata(Map.of(ARTIFACTS_MISSING_KEY, true));
    }

    for (int attempt = 1; attempt <= TASK_LOAD_ATTEMPTS; attempt++) {
      try {
        return loadTask(active.connection(), update.taskId());
      } catch (ConnectorException e) {
        // a wrong configuration does not heal with a retry, so it fails the push
        if (PERMANENT_ERROR_CODES.contains(e.getErrorCode())) {
          throw e;
        }
        loadFailed(update, attempt, e);
        if (attempt < TASK_LOAD_ATTEMPTS && !pause(attempt)) {
          break;
        }
      } catch (RuntimeException e) {
        LOGGER.warn(
            "Could not load A2A task {} (attempt {} of {}): {}",
            update.taskId(),
            attempt,
            TASK_LOAD_ATTEMPTS,
            e.getMessage());
        if (attempt < TASK_LOAD_ATTEMPTS && !pause(attempt)) {
          break;
        }
      }
    }
    return statusOnly.withMetadata(Map.of(ARTIFACTS_MISSING_KEY, true));
  }

  private static void loadFailed(StatusUpdateNotification update, int attempt, Exception e) {
    LOGGER.warn(
        "Could not load A2A task {} (attempt {} of {}): {}",
        update.taskId(),
        attempt,
        TASK_LOAD_ATTEMPTS,
        e.getMessage());
  }

  private A2aTask loadTask(A2aConnectionConfiguration connection, String taskId) {
    final var agentCard = agentCardFetcher.fetchAgentCardRaw(connection);
    try (var client =
        clientFactory.buildClient(
            agentCard,
            A2aSdkClientListener.NOOP,
            new A2aSdkClientConfig(TASK_LOAD_HISTORY_LENGTH, false, null))) {
      return client.getTask(taskId, TASK_LOAD_HISTORY_LENGTH);
    }
  }

  private static boolean pause(int attempt) {
    try {
      Thread.sleep(TASK_LOAD_BACKOFF_MILLIS * attempt);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static A2aTask statusOnlyTask(String taskId, String contextId, A2aTaskStatus status) {
    return A2aTask.builder().id(taskId).contextId(contextId).status(status).build();
  }

  private void verifyHmac(
      WebhookProcessingPayload payload,
      A2aWebhookProperties activeProps,
      HMACVerifier activeHmacVerifier) {
    if (enabled.equals(activeProps.shouldValidateHmac())) {
      activeHmacVerifier.verifySignature(payload);
    }
  }

  @Override
  public void deactivate() {
    LOGGER.debug("Deactivating A2A Webhook Connector");
    if (context != null) {
      context.reportHealth(Health.down());
    }
  }
}
