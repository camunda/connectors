/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT;

import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aSendMessageResult;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aOutgoingMessage;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClient;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientConfig;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientListener;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration.A2aTimeoutFallback;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration.A2aTimeoutFallback.Webhook;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aSendMessageOperationParameters;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aStandaloneOperationConfiguration.SendMessageOperationConfiguration;
import io.camunda.connector.api.error.ConnectorException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class A2aMessageSenderImpl implements A2aMessageSender {

  private static final Logger LOGGER = LoggerFactory.getLogger(A2aMessageSenderImpl.class);

  private static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(500);
  private static final Duration MAX_POLL_INTERVAL = Duration.ofSeconds(5);

  private final A2aSdkClientFactory clientFactory;
  private final A2aPushNotificationResolver pushNotificationResolver;
  private final Duration initialPollInterval;

  public A2aMessageSenderImpl(A2aSdkClientFactory clientFactory) {
    this(clientFactory, A2aPushNotificationResolver.unconfigured());
  }

  public A2aMessageSenderImpl(
      A2aSdkClientFactory clientFactory, A2aPushNotificationResolver pushNotificationResolver) {
    this(clientFactory, pushNotificationResolver, DEFAULT_POLL_INTERVAL);
  }

  public A2aMessageSenderImpl(
      A2aSdkClientFactory clientFactory,
      A2aPushNotificationResolver pushNotificationResolver,
      Duration initialPollInterval) {
    this.clientFactory = clientFactory;
    this.pushNotificationResolver = pushNotificationResolver;
    this.initialPollInterval = initialPollInterval;
  }

  @Override
  public A2aSendMessageResult sendMessage(
      A2aSdkAgentCard agentCard, SendMessageOperationConfiguration sendMessageOperation) {
    A2aOutgoingMessage message = createMessage(sendMessageOperation);
    CompletableFuture<A2aSendMessageResult> response = new CompletableFuture<>();
    A2aSdkClientListener listener =
        new A2aSdkClientListener() {
          @Override
          public void onResult(A2aSendMessageResult result) {
            response.complete(result);
          }

          @Override
          public void onError(Throwable error) {
            response.completeExceptionally(error);
          }
        };

    final var settings = sendMessageOperation.settings();
    A2aSdkClientConfig a2ASdkClientConfig = createA2aSdkClientConfig(settings);

    final long deadlineNanos = System.nanoTime() + settings.timeout().toNanos();
    try (var a2aClient = clientFactory.buildClient(agentCard, listener, a2ASdkClientConfig)) {
      LOGGER.debug("Sending a message to the remote agent: [{}]", agentCard.name());
      a2aClient.sendMessage(message);

      try {
        final var result = response.get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
        // The send always waits for the agent. A blocking send holds the job until the task ends,
        // and an agent can answer it before that. A send with a fallback returns the task at
        // once. Either way, the connector waits for a final or interrupted state.
        if (result instanceof A2aTask task && task.status().state().isSubmittedOrWorking()) {
          return awaitEndOfWork(
              a2aClient,
              task,
              settings.historyLength(),
              deadlineNanos,
              !(settings.timeoutFallback() instanceof A2aTimeoutFallback.None));
        }
        return result;
      } catch (TimeoutException e) {
        throw new ConnectorException(
            ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT,
            "Timed out waiting for response from agent.",
            e);
      } catch (InterruptedException e) {
        // Re-interrupt the thread to preserve the interrupted status
        Thread.currentThread().interrupt();
        throw new RuntimeException(e.getCause() != null ? e.getCause() : e);
      } catch (ExecutionException e) {
        throw new RuntimeException(e.getCause() != null ? e.getCause() : e);
      }
    }
  }

  private A2aTask awaitEndOfWork(
      A2aSdkClient a2aClient,
      A2aTask task,
      int historyLength,
      long deadlineNanos,
      boolean returnRunningTaskOnTimeout)
      throws InterruptedException {
    var current = task;
    var interval = initialPollInterval;
    while (current.status().state().isSubmittedOrWorking()) {
      final long remainingNanos = deadlineNanos - System.nanoTime();
      if (remainingNanos <= 0) {
        if (returnRunningTaskOnTimeout) {
          // The timeout fallback takes over: the process gets the running task and its polling
          // data and continues with the polling or the webhook connector.
          return current;
        }
        throw new ConnectorException(
            ERROR_CODE_A2A_CLIENT_SEND_MESSAGE_RESPONSE_TIMEOUT,
            "Timed out waiting for the task of the agent to finish. Its state is '"
                + current.status().state().asString()
                + "'.");
      }
      TimeUnit.NANOSECONDS.sleep(Math.min(interval.toNanos(), remainingNanos));
      interval =
          interval.multipliedBy(2).compareTo(MAX_POLL_INTERVAL) > 0
              ? MAX_POLL_INTERVAL
              : interval.multipliedBy(2);
      LOGGER.debug("Waiting for task [{}] of the remote agent to finish", current.id());
      current = a2aClient.getTask(current.id(), historyLength);
    }
    return current;
  }

  private A2aSdkClientConfig createA2aSdkClientConfig(A2aCommonSendMessageConfiguration settings) {
    final var fallback = settings.timeoutFallback();

    A2aSdkClientConfig.PushNotificationConfig pushNotificationConfig = null;
    if (fallback instanceof Webhook webhook) {
      pushNotificationConfig = pushNotificationResolver.resolve(webhook);
    }
    // With a fallback, the send returns the task at once, because a blocking send gives no task ID
    // before the task ends. The connector then waits by reading the task, up to the timeout.
    final var blocking = fallback instanceof A2aTimeoutFallback.None;
    return new A2aSdkClientConfig(settings.historyLength(), blocking, pushNotificationConfig);
  }

  private static A2aOutgoingMessage createMessage(
      SendMessageOperationConfiguration sendMessageOperation) {
    A2aSendMessageOperationParameters parameters = sendMessageOperation.params();
    return new A2aOutgoingMessage(
        parameters.text(),
        parameters.documents(),
        parameters.contextId(),
        parameters.taskId(),
        parameters.referenceTaskIds());
  }
}
