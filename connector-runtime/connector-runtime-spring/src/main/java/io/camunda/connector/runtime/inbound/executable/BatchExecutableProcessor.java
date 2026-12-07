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
package io.camunda.connector.runtime.inbound.executable;

import dev.failsafe.Failsafe;
import dev.failsafe.RetryPolicy;
import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.api.inbound.Activity;
import io.camunda.connector.api.inbound.ActivityBuilder;
import io.camunda.connector.api.inbound.ActivityLogTag;
import io.camunda.connector.api.inbound.Health;
import io.camunda.connector.api.inbound.InboundConnectorContext;
import io.camunda.connector.api.inbound.InboundConnectorExecutable;
import io.camunda.connector.api.inbound.Severity;
import io.camunda.connector.api.inbound.webhook.WebhookConnectorExecutable;
import io.camunda.connector.runtime.core.inbound.ExecutableId;
import io.camunda.connector.runtime.core.inbound.InboundConnectorContextFactory;
import io.camunda.connector.runtime.core.inbound.InboundConnectorFactory;
import io.camunda.connector.runtime.core.inbound.InboundConnectorManagementContext;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogEntry;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogWriter;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivitySource;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails.InvalidInboundConnectorDetails;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails.ValidInboundConnectorDetails;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.Activated;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.ConnectorNotRegistered;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.FailedToActivate;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.InvalidDefinition;
import io.camunda.connector.runtime.inbound.webhook.WebhookConnectorRegistry;
import io.camunda.connector.runtime.metrics.ConnectorsInboundMetrics;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

public class BatchExecutableProcessor {

  private static final Logger LOG = LoggerFactory.getLogger(BatchExecutableProcessor.class);
  private final InboundConnectorFactory connectorFactory;
  private final InboundConnectorContextFactory connectorContextFactory;
  private final ConnectorsInboundMetrics connectorsInboundMetrics;
  private final WebhookConnectorRegistry webhookConnectorRegistry;

  private final ActivityLogWriter activityLogWriter;

  public BatchExecutableProcessor(
      InboundConnectorFactory connectorFactory,
      InboundConnectorContextFactory connectorContextFactory,
      ConnectorsInboundMetrics connectorsInboundMetrics,
      @Autowired(required = false) WebhookConnectorRegistry webhookConnectorRegistry,
      ActivityLogWriter activityLogWriter) {
    this.connectorFactory = connectorFactory;
    this.connectorContextFactory = connectorContextFactory;
    this.connectorsInboundMetrics = connectorsInboundMetrics;
    this.webhookConnectorRegistry = webhookConnectorRegistry;
    this.activityLogWriter = activityLogWriter;
  }

  /**
   * Activates a batch of inbound connectors. Guarantees that all connectors are activated or none
   * (except non-registered connectors, which can be activated by a different runtime - those are
   * considered valid).
   */
  public Map<ExecutableId, RegisteredExecutable> activateBatch(
      Map<ExecutableId, InboundConnectorDetails> request,
      Consumer<InboundExecutableEvent.Cancelled> cancellationCallback) {

    final Map<ExecutableId, RegisteredExecutable> alreadyActivated = new HashMap<>();

    for (var entry : request.entrySet()) {
      final ExecutableId id = entry.getKey();
      final InboundConnectorDetails maybeValidData = entry.getValue();
      final ValidInboundConnectorDetails data;

      if (maybeValidData instanceof InvalidInboundConnectorDetails invalid) {
        var reason =
            invalid.error().getMessage() != null
                ? invalid.error().getMessage()
                : invalid.error().getClass().getSimpleName();
        alreadyActivated.put(
            id,
            new RegisteredExecutable.InvalidDefinition(
                invalid,
                reason,
                id,
                Health.down(new RuntimeException("Invalid connector definition: " + reason))));
        continue;
      } else {
        data = (ValidInboundConnectorDetails) maybeValidData;
      }

      final RegisteredExecutable result =
          activateSingle(
              data, t -> cancellationCallback.accept(new InboundExecutableEvent.Cancelled(id, t)));

      switch (result) {
        case Activated activated -> alreadyActivated.put(id, activated);
        case ConnectorNotRegistered notRegistered -> alreadyActivated.put(id, notRegistered);
        case InvalidDefinition invalid -> alreadyActivated.put(id, invalid);
        case RegisteredExecutable.Cancelled cancelled -> alreadyActivated.put(id, cancelled);
        case FailedToActivate failed -> {
          LOG.error(
              "Failed to activate connector of type '{}' with deduplication ID '{}', reason: {}. "
                  + "All previously activated executables from this batch will be discarded.",
              failed.data().type(),
              failed.data().deduplicationId(),
              failed.reason());

          // deactivate all previously activated connectors
          deactivateBatch(new ArrayList<>(alreadyActivated.values()));

          var failureReasonForOthers =
              "Process contains invalid connector(s): "
                  + String.join(
                      ", ",
                      failed.data().connectorElements().stream()
                          .map(e -> e.element().elementId())
                          .toList())
                  + ". Reason: "
                  + failed.reason();

          Map<ExecutableId, RegisteredExecutable> notActivated = new HashMap<>();
          for (var failedEntry : request.entrySet()) {
            if (!failedEntry.getKey().equals(id)) {
              notActivated.put(
                  failedEntry.getKey(),
                  new FailedToActivate(
                      failedEntry.getValue(),
                      failureReasonForOthers,
                      failedEntry.getKey(),
                      Health.down(new RuntimeException(failureReasonForOthers)),
                      failed.retryable()));
            }
          }
          notActivated.put(id, failed);
          return notActivated;
        }
      }
    }
    return alreadyActivated;
  }

  private RegisteredExecutable activateSingle(
      InboundConnectorDetails data, Consumer<Throwable> cancellationCallback) {

    final ExecutableId id = ExecutableId.fromDeduplicationId(data.deduplicationId());
    if (data instanceof InvalidInboundConnectorDetails invalid) {
      var reason =
          invalid.error().getMessage() != null
              ? invalid.error().getMessage()
              : invalid.error().getClass().getSimpleName();
      return new InvalidDefinition(
          invalid,
          reason,
          id,
          Health.down(new RuntimeException("Invalid connector definition: " + reason)));
    }
    var validData = (ValidInboundConnectorDetails) data;

    final InboundConnectorExecutable<InboundConnectorContext> executable;
    final InboundConnectorManagementContext context;

    try {
      executable = connectorFactory.getInstance(data.type());
      context =
          (InboundConnectorManagementContext)
              connectorContextFactory.createContext(
                  validData, cancellationCallback, executable.getClass(), activityLogWriter);
    } catch (NoSuchElementException e) {
      LOG.warn("Failed to create executable", e);
      return new ConnectorNotRegistered(
          validData,
          id,
          Health.down(new RuntimeException("Connector " + validData.type() + " not registered")));
    }

    if (webhookConnectorRegistry == null && executable instanceof WebhookConnectorExecutable) {
      LOG.error("Webhook connector is not supported in this environment");
      context.reportHealth(
          Health.down(
              new UnsupportedOperationException(
                  "Webhook connectors are not supported in this environment")));
      return new ConnectorNotRegistered(
          validData,
          id,
          Health.down(new RuntimeException("Connector " + validData.type() + " not registered")));
    }
    final Activated activated;
    try {
      activated = doActivate(executable, context, id);
    } catch (Exception e) {
      LOG.error("Failed to activate connector", e);
      connectorsInboundMetrics.increaseActivationFailure(data.connectorElements().getFirst());
      var reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
      var retryable = TransientActivationFailure.isCause(e);
      if (retryable) {
        // the activation is retried automatically: release what a partial activation acquired
        deactivateAfterFailedActivation(executable);
      }
      return new FailedToActivate(
          data, reason, id, Health.down(new RuntimeException(reason)), retryable);
    }
    log(
        id,
        Activity.newBuilder()
            .withSeverity(Severity.INFO)
            .withTag(ActivityLogTag.LIFECYCLE)
            .withMessage(
                String.format(
                    "Activated inbound connector %s with deduplication ID '%s'",
                    data.type(), data.deduplicationId())));
    connectorsInboundMetrics.increaseActivation(data.connectorElements().getFirst());
    return activated;
  }

  /**
   * Handles the webhook registration (if applicable) and activates the executable. Throws on
   * failure so callers can apply their own error-handling strategy.
   */
  private Activated doActivate(
      InboundConnectorExecutable<InboundConnectorContext> executable,
      InboundConnectorManagementContext context,
      ExecutableId id)
      throws Exception {
    var activated = new Activated(executable, context, id);
    if (executable instanceof WebhookConnectorExecutable) {
      LOG.debug("Registering webhook: {}", context.getDefinition().type());
      if (webhookConnectorRegistry.register(activated)) {
        try {
          executable.activate(context);
        } catch (Exception e) {
          // free the path, otherwise the failed instance would block it until the runtime restarts
          deregisterAfterFailedActivation(activated, e);
          throw e;
        }
      }
    } else {
      executable.activate(context);
    }
    return activated;
  }

  private void deactivateAfterFailedActivation(InboundConnectorExecutable<?> executable) {
    try {
      executable.deactivate();
    } catch (Exception e) {
      LOG.debug("Failed to deactivate executable after failed activation", e);
    }
  }

  private void deregisterAfterFailedActivation(Activated activated, Exception activationError) {
    try {
      webhookConnectorRegistry.deregister(activated);
    } catch (Exception e) {
      LOG.error("Failed to deregister webhook after failed activation", e);
      activationError.addSuppressed(e);
    }
  }

  /** Deactivates a single inbound connector. */
  public void deactivateSingle(RegisteredExecutable executable) {
    if (executable instanceof Activated activated) {
      try {
        if (activated.executable() instanceof WebhookConnectorExecutable) {
          LOG.debug("Unregistering webhook: {}", activated.context().getDefinition().type());
          webhookConnectorRegistry.deregister(activated);
        }
        activated.executable().deactivate();
        log(
            executable.id(),
            Activity.newBuilder()
                .withSeverity(Severity.INFO)
                .withTag(ActivityLogTag.LIFECYCLE)
                .withMessage(
                    "Deactivated executable: "
                        + activated.context().getDefinition().type()
                        + " with executable ID "
                        + activated.id()));
      } catch (Exception e) {
        LOG.error("Failed to deactivate executable", e);
      }
      connectorsInboundMetrics.increaseDeactivation(
          activated.context().connectorElements().getFirst());
    }
  }

  /** Deactivates a batch of inbound connectors. */
  public void deactivateBatch(List<RegisteredExecutable> executables) {
    for (var executable : executables) {
      deactivateSingle(executable);
    }
  }

  /**
   * Resets an executable by deactivating it (if currently active) and re-activating it with a fresh
   * instance, reusing the same context. Only {@link Activated} and {@link
   * RegisteredExecutable.Cancelled} states are supported.
   *
   * @param executable the executable to reset
   * @return a {@link CompletableFuture} that resolves to the new {@link Activated} executable
   * @throws IllegalStateException if the executable is not in a resettable state
   */
  public CompletableFuture<Activated> restartFromContext(RegisteredExecutable executable) {
    RegisteredExecutable.Cancelled cancelled =
        switch (executable) {
          case Activated activated -> {
            LOG.info(
                "Resetting activated inbound connector of type '{}'",
                activated.context().getDefinition().type());
            deactivateSingle(activated);
            yield new RegisteredExecutable.Cancelled(
                activated.executable(), activated.context(), null, activated.id());
          }
          case RegisteredExecutable.Cancelled c -> {
            LOG.info(
                "Resetting cancelled inbound connector of type '{}'",
                c.context().getDefinition().type());
            yield c;
          }
          default ->
              throw new IllegalStateException(
                  "Cannot reset connector in state: "
                      + executable.getClass().getSimpleName()
                      + ". Only Activated or Cancelled executables can be reset.");
        };

    return doRestartFromContext(cancelled, 0, Duration.ZERO);
  }

  public CompletableFuture<Activated> restartFromContext(
      RegisteredExecutable.Cancelled cancelled, ConnectorRetryException retryException) {
    return doRestartFromContext(
        cancelled, retryException.getRetries(), retryException.getBackoffDuration());
  }

  private CompletableFuture<Activated> doRestartFromContext(
      RegisteredExecutable.Cancelled cancelled, int maxRetries, Duration backoff) {
    InboundConnectorExecutable<InboundConnectorContext> newExecutable =
        connectorFactory.getInstance(cancelled.context().getDefinition().type());
    LOG.warn("Inbound connector executable has requested its reactivation");
    try {
      RetryPolicy<Object> retryPolicy =
          RetryPolicy.builder()
              .withDelay(backoff)
              .onFailedAttempt(event ->
                  LOG.error(
                      "Reactivation failed for inbound connector: {}",
                      cancelled.context().getDefinition().type(),
                      event.getLastException()))
              .onRetry(event ->
                  LOG.warn(
                      "Failure #{} to reactivate connector: {}. Retrying.",
                      event.getAttemptCount(),
                      cancelled.context().getDefinition().type()))
              .withMaxRetries(maxRetries)
              .build();
      return Failsafe.with(retryPolicy)
          .getAsync(() -> tryRestart(newExecutable, cancelled.context()));
    } catch (Exception e) {
      return CompletableFuture.failedFuture(e);
    }
  }

  private Activated tryRestart(
      InboundConnectorExecutable<InboundConnectorContext> executable,
      InboundConnectorManagementContext context) {
    try {
      var executableId =
          ExecutableId.fromDeduplicationId(context.getDefinition().deduplicationId());
      var activated = doActivate(executable, context, executableId);
      LOG.info("Activation successful for {}", context.getDefinition().type());
      return activated;
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  public RegisteredExecutable.Cancelled cancelExecutable(Activated activated, Throwable throwable) {
    try {
      activated.executable().deactivate();
      activated.context().reportHealth(throwable != null ? Health.down(throwable) : Health.down());
      return new RegisteredExecutable.Cancelled(
          activated.executable(), activated.context(), throwable, activated.id());
    } catch (Exception e) {
      LOG.error("Failed to deactivate connector", e);
      throw new RuntimeException("Failed to deactivate connector", e);
    }
  }

  private void log(ExecutableId id, ActivityBuilder activityBuilder) {
    final var activityLogEntry =
        new ActivityLogEntry(id, ActivitySource.RUNTIME, activityBuilder.build());
    activityLogWriter.log(activityLogEntry);
  }
}
