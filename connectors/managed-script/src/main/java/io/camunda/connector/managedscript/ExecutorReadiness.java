/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript;

import io.camunda.connector.managedscript.api.ErrorCode;
import io.camunda.connector.managedscript.api.ManagedCodeProvider;
import io.camunda.connector.managedscript.api.ProvisioningException;
import io.camunda.connector.managedscript.api.ScriptLanguage;
import java.time.Duration;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the executor of each language ready in the background, so that jobs wait for it instead of
 * provisioning it. Each language has its own attempt, on its own thread, so that a failing executor
 * does not hold back the others.
 *
 * <p>A retryable failure, such as throttling, is tried again with a jittered backoff that doubles
 * up to 1 minute, until it succeeds or the cloud retry limit expires. A permission denial counts as
 * retryable while the grants of a new cluster propagate: within the grant-propagation window from
 * the first attempt of this runtime. A permanent failure completes the attempt exceptionally, and
 * the first job after the backoff starts a new one, so that a fix is picked up without a restart
 * and a burst of jobs does not repeat the attempt.
 */
final class ExecutorReadiness implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(ExecutorReadiness.class);
  private static final Duration MAX_BACKOFF = Duration.ofMinutes(1);

  private final ManagedCodeProvider provider;
  private final Duration retryBackoff;
  private final Duration grantPropagationWindow;
  private final LongSupplier nanoTime;
  private final ScheduledExecutorService scheduler;
  private final Map<ScriptLanguage, Attempts> languages = new EnumMap<>(ScriptLanguage.class);

  // Never retain provider messages, exceptions, clients or credentials across eviction.
  static final class History {
    private Long firstAttemptNanos;
    private final Map<ScriptLanguage, Long> failingSince = new EnumMap<>(ScriptLanguage.class);
    private final Map<ScriptLanguage, Long> throttledSince = new EnumMap<>(ScriptLanguage.class);
    private final Map<ScriptLanguage, TerminalFailure> failures =
        new EnumMap<>(ScriptLanguage.class);
    private final EnumSet<ScriptLanguage> recovering = EnumSet.noneOf(ScriptLanguage.class);
  }

  private record TerminalFailure(ErrorCode code, long atNanos, boolean reported) {}

  private final History history;
  private final Duration cloudRetryLimit;

  private volatile boolean closed;

  /**
   * @param retryBackoff the first backoff of a retryable failure, and how long a permanent failure
   *     is kept before a job tries again
   */
  ExecutorReadiness(
      ManagedCodeProvider provider, Duration retryBackoff, Duration grantPropagationWindow) {
    this(provider, retryBackoff, grantPropagationWindow, System::nanoTime);
  }

  ExecutorReadiness(
      ManagedCodeProvider provider,
      Duration retryBackoff,
      Duration grantPropagationWindow,
      LongSupplier nanoTime) {
    this(provider, retryBackoff, grantPropagationWindow, nanoTime, new History(), null);
  }

  ExecutorReadiness(
      ManagedCodeProvider provider,
      Duration retryBackoff,
      Duration grantPropagationWindow,
      LongSupplier nanoTime,
      History history,
      Duration cloudRetryLimit) {
    this.history = history;
    this.cloudRetryLimit = cloudRetryLimit;
    this.provider = provider;
    this.retryBackoff = retryBackoff;
    this.grantPropagationWindow = grantPropagationWindow;
    this.nanoTime = nanoTime;
    // One thread per language: an attempt blocks while the provider creates an executor.
    final var executor =
        new ScheduledThreadPoolExecutor(
            ScriptLanguage.values().length,
            runnable -> {
              final var thread = new Thread(runnable, "managed-code-executors");
              thread.setDaemon(true);
              return thread;
            });
    executor.setRemoveOnCancelPolicy(true);
    this.scheduler = executor;
    for (var language : ScriptLanguage.values()) {
      languages.put(language, new Attempts());
    }
  }

  /** Starts making every executor ready, once the runtime is ready. */
  void startAll() {
    for (var language : ScriptLanguage.values()) {
      start(language);
    }
  }

  boolean isCloudEnvironment() {
    return cloudRetryLimit != null;
  }

  synchronized CompletableFuture<Void> startForJob(ScriptLanguage language) {
    // The first job after eviction may arrive after the backoff and must still see the failure.
    var failure = history.failures.get(language);
    if (failure != null) {
      if (!failure.reported()
          || nanoTime.getAsLong() - failure.atNanos() < retryBackoff.toNanos()) {
        history.failures.put(
            language, new TerminalFailure(failure.code(), failure.atNanos(), true));
        var ready = languages.get(language).ready;
        if (ready != null) {
          return ready;
        }
        throw new ProvisioningException(failure.code(), "Cloud executor provisioning failed");
      }
      history.failures.remove(language);
    }
    var ready = start(language);
    if (isCloudEnvironment() && !ready.isDone()) {
      throw lastingFailure(language, cloudRetryLimit).orElseGet(ExecutorReadiness::pending);
    }
    languages.get(language).unclaimedSince = null;
    return ready;
  }

  private static ProvisioningException pending() {
    return new ProvisioningException(
        ErrorCode.PROVISIONING_PENDING, "provisioning in progress; the job will be retried");
  }

  /**
   * Starts making the executor of the language ready, unless that is running or done. An attempt
   * that failed permanently is started again once the backoff has passed.
   *
   * @return completes once the executor can be invoked, or exceptionally with the {@link
   *     ProvisioningException} that failed the attempt
   */
  synchronized CompletableFuture<Void> start(ScriptLanguage language) {
    final var attempts = languages.get(language);
    if (attempts.ready != null
        && attempts.ready.isCompletedExceptionally()
        && nanoTime.getAsLong() - attempts.failedAtNanos >= retryBackoff.toNanos()) {
      attempts.ready = null;
    }
    if (attempts.ready == null) {
      attempts.ready = new CompletableFuture<>();
      if (history.firstAttemptNanos == null) {
        history.firstAttemptNanos = nanoTime.getAsLong();
      }
      schedule(language, attempts.ready, Duration.ZERO, retryBackoff);
    }
    return attempts.ready;
  }

  /** Cloud recovery spans activations. A second missing deployment must cost a retry. */
  synchronized void recordCloudInvocation(
      ScriptLanguage language, CompletableFuture<Void> invoked, boolean missing) {
    var attempts = languages.get(language);
    if (attempts.ready != invoked) {
      if (missing) {
        throw pending();
      }
      return;
    }
    if (missing) {
      restart(language, invoked);
      if (history.recovering.add(language)) {
        throw pending();
      }
    } else {
      history.recovering.remove(language);
    }
  }

  /**
   * Starts again after the executor of the language was reported missing, unless another job did
   * already: only the attempt that the job waited for is replaced, and only once it is over.
   */
  synchronized CompletableFuture<Void> restart(
      ScriptLanguage language, CompletableFuture<Void> waitedFor) {
    final var attempts = languages.get(language);
    if (attempts.ready == waitedFor && waitedFor.isDone()) {
      attempts.ready = null;
    }
    return start(language);
  }

  /**
   * The last failure of the language, when making its executor ready has kept failing for longer
   * than the given duration; empty otherwise, and during a permission denial within the window.
   * Lets waiting jobs consume their retries when a retryable failure lasts, instead of waiting
   * again on every attempt without ever raising an incident.
   */
  synchronized Optional<ProvisioningException> lastingFailure(
      ScriptLanguage language, Duration longerThan) {
    final var attempts = languages.get(language);
    final var failure = attempts.lastFailure;
    if (failure == null
        || nanoTime.getAsLong() - history.failingSince.get(language) <= longerThan.toNanos()
        || failure.permissionDenied() && withinGrantPropagationWindow()) {
      return Optional.empty();
    }

    return Optional.of(failure);
  }

  synchronized boolean canEvict() {
    long now = nanoTime.getAsLong();
    // Allow a delayed activation to claim the executor, but don't pin abandoned jobs forever.
    long grace = retryBackoff.multipliedBy(2).toNanos();
    for (var attempt : languages.values()) {
      if (attempt.ready != null && !attempt.ready.isDone()) {
        return false;
      }
      if (attempt.unclaimedSince != null && now - attempt.unclaimedSince < grace) {
        return false;
      }
    }
    return true;
  }

  synchronized void clearThrottle(ScriptLanguage language) {
    history.throttledSince.remove(language);
  }

  synchronized boolean throttlingLasts(ScriptLanguage language, Duration limit) {
    long now = nanoTime.getAsLong();
    return now - history.throttledSince.computeIfAbsent(language, ignored -> now) > limit.toNanos();
  }

  /** Completes the attempts that are still running, so that no job waits for them. */
  @Override
  public void close() {
    closed = true;
    scheduler.shutdownNow();
    synchronized (this) {
      for (var attempts : languages.values()) {
        if (attempts.ready != null) {
          attempts.ready.completeExceptionally(stopped());
        }
      }
    }
  }

  private void schedule(
      ScriptLanguage language, CompletableFuture<Void> ready, Duration delay, Duration backoff) {
    try {
      scheduler.schedule(
          () -> attempt(language, ready, backoff), delay.toNanos(), TimeUnit.NANOSECONDS);
    } catch (RejectedExecutionException e) {
      ready.completeExceptionally(stopped());
    }
  }

  private void attempt(ScriptLanguage language, CompletableFuture<Void> ready, Duration backoff) {
    if (closed) {
      ready.completeExceptionally(stopped());
      return;
    }
    ProvisioningException failure;
    try {
      provider.ensureExecutors(language);
      succeeded(language, ready);
      return;
    } catch (ProvisioningException e) {
      failure = e;
    } catch (RuntimeException e) {
      // Only the type: the message of an unexpected exception may quote anything.
      failure =
          new ProvisioningException(
              ErrorCode.PLATFORM_UNAVAILABLE,
              "Making the executor ready failed: " + e.getClass().getName(),
              e);
    }
    if (!isRetryable(language, failure)) {
      LOG.warn(
          "The managed-code executor of {} cannot be made ready by provider '{}' ({}): {}",
          language.language(),
          provider.name(),
          failure.code(),
          failure.getMessage());
      failed(language, ready, failure);
      return;
    }
    final var delay = withJitter(backoff);
    LOG.info(
        "The managed-code executor of {} is not ready ({}): {}; trying again in {}",
        language.language(),
        failure.code(),
        failure.getMessage(),
        delay);
    final var doubled = backoff.multipliedBy(2);
    schedule(language, ready, delay, doubled.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : doubled);
  }

  /** Records the failure, and whether to try again. */
  private synchronized boolean isRetryable(ScriptLanguage language, ProvisioningException failure) {
    final var attempts = languages.get(language);
    long since = history.failingSince.computeIfAbsent(language, ignored -> nanoTime.getAsLong());
    attempts.lastFailure = failure;
    if (failure.permissionDenied() && withinGrantPropagationWindow()) {
      return true;
    }
    if (!failure.code().retryable()) {
      attempts.lastFailure = null;
      history.failingSince.remove(language);
      return false;
    }
    // A permanently unavailable cloud must not occupy a cache slot indefinitely.
    return cloudRetryLimit == null || nanoTime.getAsLong() - since <= cloudRetryLimit.toNanos();
  }

  private synchronized void succeeded(ScriptLanguage language, CompletableFuture<Void> ready) {
    final var attempts = languages.get(language);
    history.failingSince.remove(language);
    attempts.lastFailure = null;
    if (isCloudEnvironment()) {
      attempts.unclaimedSince = nanoTime.getAsLong();
    }
    LOG.info(
        "The managed-code executor of {} is ready on provider '{}'",
        language.language(),
        provider.name());
    ready.complete(null);
  }

  private synchronized void failed(
      ScriptLanguage language, CompletableFuture<Void> ready, ProvisioningException failure) {
    final var attempts = languages.get(language);
    attempts.failedAtNanos = nanoTime.getAsLong();
    if (isCloudEnvironment()) {
      history.failures.put(
          language, new TerminalFailure(failure.code(), attempts.failedAtNanos, false));
    }
    attempts.lastFailure = null;
    ready.completeExceptionally(failure);
  }

  /**
   * Whether a permission denial may still come from grants that propagate: within the window from
   * the first attempt of this runtime, which no later attempt renews.
   */
  synchronized boolean withinGrantPropagationWindow() {
    return history.firstAttemptNanos != null
        && nanoTime.getAsLong() - history.firstAttemptNanos < grantPropagationWindow.toNanos();
  }

  private static ProvisioningException stopped() {
    return new ProvisioningException(
        ErrorCode.PLATFORM_INTERRUPTED, "The managed-script connector is stopping");
  }

  /**
   * Between half the backoff and the backoff, capped at 1 minute, so that runtimes started together
   * do not try again in step.
   */
  static Duration withJitter(Duration backoff) {
    final long millis = Math.max(1, Math.min(backoff.toMillis(), MAX_BACKOFF.toMillis()));
    return Duration.ofMillis(millis - ThreadLocalRandom.current().nextLong(millis / 2 + 1));
  }

  /** The current attempt of a language and its failures. */
  private static final class Attempts {
    private CompletableFuture<Void> ready;
    private Long unclaimedSince;
    private long failedAtNanos;
    private ProvisioningException lastFailure;
  }
}
