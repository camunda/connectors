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

import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.api.inbound.Health;
import io.camunda.connector.runtime.core.inbound.ExecutableId;
import io.camunda.connector.runtime.core.inbound.InboundConnectorElement;
import io.camunda.connector.runtime.core.inbound.InboundConnectorFactory;
import io.camunda.connector.runtime.core.inbound.InboundConnectorManagementContext;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogRegistry;
import io.camunda.connector.runtime.core.inbound.details.InboundConnectorDetails;
import io.camunda.connector.runtime.inbound.executable.InboundExecutableStateTransitionService.ActionType;
import io.camunda.connector.runtime.inbound.executable.InboundExecutableStateTransitionService.PlannedAction;
import io.camunda.connector.runtime.inbound.executable.InboundExecutableStateTransitionService.StateTransitionPlan;
import io.camunda.connector.runtime.inbound.executable.InboundExecutableStateTransitionService.TargetState;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.Activated;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.Cancelled;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable.FailedToActivate;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Registry for inbound executables. Orchestrates event handling, state transitions, and queries.
 */
public class InboundExecutableRegistryImpl implements InboundExecutableRegistry {

  private static final Logger LOG = LoggerFactory.getLogger(InboundExecutableRegistryImpl.class);

  private final InboundExecutableStateStore stateStore;
  private final InboundExecutableStateTransitionService stateTransitionService;
  private final InboundExecutableQueryService queryService;
  private final BatchExecutableProcessor batchExecutableProcessor;
  private final ActivityLogRegistry activityLogRegistry;

  private final BlockingQueue<InboundExecutableEvent> eventQueue = new LinkedBlockingQueue<>();
  // Per-(tenantId,bpmnProcessId) lock objects to serialize state transitions within this registry
  // instance.
  // Intentionally never evicted to avoid handing out different locks for the same key under race;
  // size grows with distinct (tenantId,bpmnProcessId) pairs observed during runtime.
  private final ConcurrentHashMap<String, Object> processLocks = new ConcurrentHashMap<>();

  private static final Duration ACTIVATION_RETRY_INITIAL_DELAY = Duration.ofSeconds(10);
  private static final Duration ACTIVATION_RETRY_MAX_DELAY = Duration.ofMinutes(5);
  // Backoff per process lock key for executables that failed to activate for a transient reason.
  private final Map<String, ActivationRetry> activationRetries = new ConcurrentHashMap<>();

  private record ActivationRetry(int attempts, long nextAttemptNanos) {}

  // replaceable in tests
  LongSupplier nanoTime = System::nanoTime;

  public InboundExecutableRegistryImpl(
      InboundConnectorFactory connectorFactory,
      BatchExecutableProcessor batchExecutableProcessor,
      ActivityLogRegistry activityLogRegistry) {

    this.stateStore = new InMemoryInboundExecutableStateStore();
    var deduplicationScopesByType =
        connectorFactory.getActiveConfigurations().stream()
            .collect(
                java.util.stream.Collectors.toMap(
                    config -> config.type(),
                    config -> config.deduplicationProperties(),
                    (a, b) -> a));
    this.stateTransitionService =
        new InboundExecutableStateTransitionService(deduplicationScopesByType, stateStore);
    this.queryService =
        new InboundExecutableQueryService(stateStore, connectorFactory, activityLogRegistry);
    this.batchExecutableProcessor = batchExecutableProcessor;
    this.activityLogRegistry = activityLogRegistry;
  }

  // Constructor for testing with injected dependencies
  InboundExecutableRegistryImpl(
      InboundExecutableStateStore stateStore,
      InboundExecutableStateTransitionService stateTransitionService,
      InboundExecutableQueryService queryService,
      BatchExecutableProcessor batchExecutableProcessor,
      ActivityLogRegistry activityLogRegistry) {
    this.stateStore = stateStore;
    this.stateTransitionService = stateTransitionService;
    this.queryService = queryService;
    this.batchExecutableProcessor = batchExecutableProcessor;
    this.activityLogRegistry = activityLogRegistry;
  }

  @Override
  public void publishEvent(InboundExecutableEvent event) {
    eventQueue.add(event);
    LOG.debug("Event added to the queue: {}", event);
  }

  @Scheduled(fixedDelay = 1000)
  void processEventQueue() {
    while (!eventQueue.isEmpty()) {
      var event = eventQueue.poll();
      if (event != null) {
        handleEvent(event);
      }
    }
  }

  void handleEvent(InboundExecutableEvent event) {
    switch (event) {
      case InboundExecutableEvent.ProcessStateChanged stateChanged ->
          handleProcessStateChanged(stateChanged);
      case InboundExecutableEvent.Cancelled cancelled -> handleCancelled(cancelled);
    }
  }

  private void handleProcessStateChanged(InboundExecutableEvent.ProcessStateChanged event) {
    LOG.debug(
        "Handling state change for process '{}' (tenant '{}') with {} active version(s)",
        event.bpmnProcessId(),
        event.tenantId(),
        event.elementsByProcessDefinitionKey().size());
    LOG.debug("Received target elements: {}", event.elementsByProcessDefinitionKey());

    var processLockKey =
        processLockKey(event.physicalTenantId(), event.tenantId(), event.bpmnProcessId());

    synchronized (processLocks.computeIfAbsent(processLockKey, k -> new Object())) {
      try {
        List<InboundConnectorElement> allElements =
            event.elementsByProcessDefinitionKey().values().stream().flatMap(List::stream).toList();

        var targetState = stateTransitionService.computeTargetState(allElements);
        var currentState =
            stateTransitionService.computeCurrentState(
                event.physicalTenantId(), event.bpmnProcessId(), event.tenantId());
        var plan = stateTransitionService.determineActions(targetState, currentState);

        if (!plan.isEmpty()) {
          executeStateTransition(plan, targetState);
        }

      } catch (Exception e) {
        LOG.error("Failed to handle state change for process '{}'", event.bpmnProcessId(), e);
      }
    }
  }

  private void executeStateTransition(StateTransitionPlan plan, TargetState target) {
    // Process actions in order: deactivate first, then updates, then activate
    // This ensures we free resources before allocating new ones

    // 1. Deactivate executables no longer needed and purge their logs
    var toDeactivatePermanently = plan.getExecutableIds(ActionType.DEACTIVATE);
    deactivateExecutables(toDeactivatePermanently);
    toDeactivatePermanently.forEach(activityLogRegistry::remove);

    // 2. Restart executables (deactivate + activate)
    var toRestart = plan.getExecutableIds(ActionType.RESTART);
    deactivateExecutables(toRestart);

    // 3. Replace executables with invalid ones due to cross-version conflicts
    replaceWithInvalidExecutables(plan.getExecutableIds(ActionType.REPLACE_WITH_INVALID), target);

    // 4. Hot-swap elements for compatible executables
    processHotSwaps(plan.getExecutableIds(ActionType.HOT_SWAP), target);

    // 5. Activate new executables + restarted ones
    var toActivate = new java.util.HashSet<>(plan.getExecutableIds(ActionType.ACTIVATE));
    toActivate.addAll(toRestart);
    activateExecutables(toActivate, target);
  }

  private void deactivateExecutables(List<ExecutableId> toDeactivate) {
    if (toDeactivate.isEmpty()) {
      return;
    }
    var executablesToDeactivate =
        toDeactivate.stream().map(stateStore::remove).filter(Objects::nonNull).toList();
    batchExecutableProcessor.deactivateBatch(executablesToDeactivate);
  }

  /**
   * Process hot-swaps (in-place element updates). If a hot-swap fails, the executable remains in
   * its current state with the old elements. This is likely a runtime bug that should be
   * investigated rather than automatically retried.
   */
  private void processHotSwaps(List<ExecutableId> hotSwaps, TargetState target) {
    for (ExecutableId id : hotSwaps) {
      var activated = (Activated) stateStore.get(id);
      var newDetails = target.valid().get(id);
      try {
        updateExecutableContext(activated, newDetails);
        LOG.debug(
            "Hot-swapped executable '{}' with elements from {} version(s)",
            id,
            countVersions(newDetails.connectorElements()));
      } catch (Exception e) {
        LOG.error(
            "Failed to hot-swap executable '{}'. The executable will continue running with "
                + "its previous configuration. This is likely a bug in the connector runtime.",
            id,
            e);
        // Don't deactivate or restart - leave it running with old config
        // User can fix by redeploying or restarting the runtime
      }
    }
  }

  /**
   * Replaces existing executables with invalid ones due to cross-version configuration conflicts.
   * The existing executable is deactivated and replaced with an invalid definition. User can fix
   * this by deploying a new version with correct configuration.
   */
  private void replaceWithInvalidExecutables(List<ExecutableId> invalidations, TargetState target) {
    for (ExecutableId id : invalidations) {
      var existingExecutable = stateStore.remove(id);
      if (existingExecutable instanceof Activated activated) {
        batchExecutableProcessor.deactivateBatch(List.of(activated));
      }
      var invalid = target.invalid().get(id);
      var reason =
          invalid.error().getMessage() != null
              ? invalid.error().getMessage()
              : invalid.error().getClass().getSimpleName();
      stateStore.put(
          id,
          new RegisteredExecutable.InvalidDefinition(
              invalid,
              reason,
              id,
              Health.down(new RuntimeException("Invalid connector definition: " + reason))));
    }
  }

  private void activateExecutables(java.util.Set<ExecutableId> toActivate, TargetState target) {
    if (toActivate.isEmpty()) {
      return;
    }
    Map<ExecutableId, InboundConnectorDetails> connectorsToActivate = new HashMap<>();
    for (ExecutableId id : toActivate) {
      InboundConnectorDetails details = target.get(id);
      if (details != null) {
        connectorsToActivate.put(id, details);
      }
    }
    var activationResult =
        batchExecutableProcessor.activateBatch(connectorsToActivate, this::createCancellation);
    stateStore.putAll(activationResult);
  }

  private void updateExecutableContext(
      Activated activated, InboundConnectorDetails.ValidInboundConnectorDetails newDetails) {
    var context = activated.context();
    if (context instanceof InboundConnectorManagementContext managementContext) {
      managementContext.updateConnectorDetails(newDetails);
    } else {
      throw new IllegalStateException(
          "Cannot update context: not an InboundConnectorManagementContext");
    }
  }

  private int countVersions(List<InboundConnectorElement> elements) {
    return (int) elements.stream().map(e -> e.element().processDefinitionKey()).distinct().count();
  }

  public void createCancellation(InboundExecutableEvent.Cancelled cancelEvent) {
    RegisteredExecutable executable = stateStore.get(cancelEvent.id());
    if (executable instanceof Activated) {
      this.publishEvent(cancelEvent);
    } else {
      throw new IllegalStateException("Cannot cancel executable that is not activated");
    }
  }

  private void handleCancelled(InboundExecutableEvent.Cancelled cancelled) {
    RegisteredExecutable executable = stateStore.get(cancelled.id());
    if (executable instanceof Activated activated) {
      Cancelled cancelledExecutable =
          batchExecutableProcessor.cancelExecutable(activated, cancelled.throwable());
      stateStore.replace(cancelled.id(), cancelledExecutable);

      if (cancelled.throwable() instanceof ConnectorRetryException retryException) {
        scheduleRetry(cancelled.id(), cancelledExecutable, retryException);
      }
    } else {
      LOG.error(
          "Attempted to cancel an inbound connector executable that is not in the active state");
    }
  }

  private void scheduleRetry(
      ExecutableId id, Cancelled cancelledExecutable, ConnectorRetryException retryException) {
    batchExecutableProcessor
        .restartFromContext(cancelledExecutable, retryException)
        .thenAccept(activated -> {
          stateStore.replace(id, activated);
          LOG.info("Connector restarted successfully");
        })
        .exceptionally(throwable -> {
          LOG.error("The inbound connector could not be restarted", throwable);
          return null;
        });
  }

  /**
   * Retries activations that failed for a transient reason (see {@link
   * TransientActivationFailure}), for example because the cluster could not process commands while
   * the runtime activated its connectors. All such executables of a process are restarted together
   * through the same locked state transition as {@link #reset}, with exponential backoff per
   * process.
   *
   * <p>Runs on the shared task scheduler like the event queue, so it never races with event
   * handling. To keep an outage from blocking that scheduler, a sweep stops at the first process
   * that fails again for a transient reason: while the cluster is still down, the others would fail
   * the same way. They stay due and are tried in a later sweep.
   */
  @Scheduled(fixedDelay = 10000)
  void retryTransientActivationFailures() {
    var failedByProcess = new HashMap<String, List<FailedToActivate>>();
    for (var executable : stateStore.getAllExecutables()) {
      if (executable instanceof FailedToActivate failed && failed.retryable()) {
        failedByProcess
            .computeIfAbsent(extractProcessLockKey(failed), k -> new ArrayList<>())
            .add(failed);
      }
    }
    activationRetries.keySet().retainAll(failedByProcess.keySet());

    // never-attempted processes first, then the longest overdue, so processes that keep failing
    // cannot starve one that would recover
    var now = nanoTime.getAsLong();
    var due =
        failedByProcess.keySet().stream()
            .filter(key -> overdueNanos(key, now) >= 0)
            .sorted(Comparator.comparingLong((String key) -> overdueNanos(key, now)).reversed())
            .toList();
    for (var key : due) {
      var retry = activationRetries.get(key);
      var attempts = retry == null ? 0 : retry.attempts();
      if (!retryActivation(key, failedByProcess.get(key), attempts)) {
        break;
      }
    }
  }

  private long overdueNanos(String processLockKey, long now) {
    var retry = activationRetries.get(processLockKey);
    return retry == null ? Long.MAX_VALUE : now - retry.nextAttemptNanos();
  }

  /** Returns {@code false} if the process failed again for a transient reason. */
  private boolean retryActivation(
      String processLockKey, List<FailedToActivate> failed, int attempts) {
    synchronized (processLocks.computeIfAbsent(processLockKey, k -> new Object())) {
      // a redeploy or reset may have replaced the executables since they were collected
      var stillFailed = failed.stream().filter(f -> stateStore.get(f.id()) == f).toList();
      if (stillFailed.isEmpty()) {
        return true;
      }
      LOG.info(
          "Retrying activation of {} inbound connector executable(s) that failed for a transient"
              + " reason (attempt {}): {}",
          stillFailed.size(),
          attempts + 1,
          stillFailed.stream().map(FailedToActivate::reason).distinct().toList());

      var elements =
          stillFailed.stream().flatMap(f -> f.data().connectorElements().stream()).toList();
      var plan =
          new StateTransitionPlan(
              stillFailed.stream()
                  .map(f -> new PlannedAction(f.id(), ActionType.RESTART))
                  .toList());
      executeStateTransition(plan, stateTransitionService.computeTargetState(elements));

      var delay = ACTIVATION_RETRY_INITIAL_DELAY.multipliedBy(1L << Math.min(attempts, 10));
      if (delay.compareTo(ACTIVATION_RETRY_MAX_DELAY) > 0) {
        delay = ACTIVATION_RETRY_MAX_DELAY;
      }
      activationRetries.put(
          processLockKey,
          new ActivationRetry(attempts + 1, nanoTime.getAsLong() + delay.toNanos()));

      return stillFailed.stream()
          .noneMatch(
              f -> stateStore.get(f.id()) instanceof FailedToActivate again && again.retryable());
    }
  }

  @Override
  public List<ActiveExecutableResponse> query(Consumer<ActiveExecutableQuery> filter) {
    var query = new ActiveExecutableQuery();
    Optional.ofNullable(filter).ifPresent(f -> f.accept(query));
    return queryService.query(query);
  }

  @Override
  public String getConnectorName(String type) {
    return queryService.getConnectorName(type);
  }

  @Override
  public RegisteredExecutable reset(ExecutableId id) {
    // Peek at the current state to determine the process lock key before entering the synchronized
    // block. This prevents a race condition where a concurrent redeploy (handleProcessStateChanged)
    // could run during restart, leaving the newly-activated executable invisible to the state
    // machine (zombie connector).
    var processLockKey = extractProcessLockKey(validateResettable(id));
    synchronized (processLocks.computeIfAbsent(processLockKey, k -> new Object())) {
      // Re-validate inside the lock; state may have changed since the peek
      var current = validateResettable(id);

      // Reuse the standard state-transition pipeline: build a target state from the current
      // elements and issue a RESTART plan. On activation failure, activateBatch stores a
      // FailedToActivate entry so the executable remains visible and retryable by operators.
      var targetState =
          stateTransitionService.computeTargetState(extractConnectorElements(current));
      executeStateTransition(
          new StateTransitionPlan(List.of(new PlannedAction(id, ActionType.RESTART))), targetState);

      var result = stateStore.get(id);
      LOG.info(
          "Connector executable '{}' reset, new state: {}",
          id,
          result == null ? "absent" : result.getClass().getSimpleName());
      return result;
    }
  }

  private RegisteredExecutable validateResettable(ExecutableId id) {
    var current = stateStore.get(id);
    if (current == null) {
      throw new IllegalArgumentException("No executable found with ID: " + id);
    }
    if (!(current instanceof Activated)
        && !(current instanceof Cancelled)
        && !(current instanceof FailedToActivate)) {
      throw new IllegalStateException(
          "Cannot reset executable '"
              + id
              + "': not in a resettable state, was: "
              + current.getClass().getSimpleName());
    }
    return current;
  }

  private List<InboundConnectorElement> extractConnectorElements(RegisteredExecutable executable) {
    return switch (executable) {
      case Activated a -> a.context().connectorElements();
      case Cancelled c -> c.context().connectorElements();
      case FailedToActivate f -> f.data().connectorElements();
      default ->
          throw new IllegalArgumentException(
              "Cannot extract connector elements from: " + executable.getClass().getSimpleName());
    };
  }

  /**
   * Derives the process-level lock key from a registered executable, matching the key used by
   * {@link #handleProcessStateChanged} to synchronize state transitions.
   */
  private String extractProcessLockKey(RegisteredExecutable executable) {
    var element = extractConnectorElements(executable).getFirst();
    return processLockKey(
        element.physicalTenantId(), element.tenantId(), element.element().bpmnProcessId());
  }

  private String processLockKey(String physicalTenantId, String tenantId, String bpmnProcessId) {
    return physicalTenantId + " " + tenantId + " " + bpmnProcessId;
  }

  @Scheduled(fixedDelay = 30000)
  void logHealthStatus() {
    var health = queryService.aggregateHealth();
    if (health.getStatus() == Health.Status.DOWN) {
      LOG.warn("Inbound connector health: {}", health);
    } else {
      LOG.debug("Inbound connector health: {}", health);
    }
  }
}
