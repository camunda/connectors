/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound;

import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientConfig.PushNotificationConfig;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode.Asynchronous;
import java.util.List;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;

/**
 * Decides where and how the remote agent calls back.
 *
 * <p>A Webhook ID is enough: the callback URL and the credentials come from the runtime settings. A
 * value that the modeler enters replaces the matching derived value.
 */
public class A2aPushNotificationResolver {

  private final A2aWebhookCallbackSettings settings;

  public A2aPushNotificationResolver(A2aWebhookCallbackSettings settings) {
    this.settings = settings;
  }

  public static A2aPushNotificationResolver unconfigured() {
    return new A2aPushNotificationResolver(A2aWebhookCallbackSettings.unconfigured());
  }

  /** The push notification configuration, or empty when the modeler reads the task by polling. */
  public Optional<PushNotificationConfig> resolve(Asynchronous asynchronous) {
    if (!asynchronous.hasWebhook()) {
      return Optional.empty();
    }

    final var webhookId = asynchronous.hasWebhookId() ? asynchronous.webhookId() : null;
    final var derived = webhookId != null ? settings.credentialsFor(webhookId) : null;

    final String url;
    if (StringUtils.isNotBlank(asynchronous.webhookUrl())) {
      url = asynchronous.webhookUrl();
    } else if (webhookId != null) {
      url = settings.urlFor(webhookId);
    } else {
      return Optional.empty();
    }
    final var token =
        StringUtils.isNotBlank(asynchronous.token())
            ? asynchronous.token()
            : (derived != null ? derived.token() : null);
    final var explicitCredentials = StringUtils.isNotBlank(asynchronous.credentials());
    final var credentials =
        explicitCredentials
            ? asynchronous.credentials()
            : (derived != null ? derived.basicCredentials() : null);

    // the derived credentials are Basic credentials, so the scheme needs no entry of the modeler
    final List<String> schemes =
        !asynchronous.authenticationSchemes().isEmpty()
            ? asynchronous.authenticationSchemes()
            : (!explicitCredentials && derived != null ? List.of("Basic") : List.of());

    return Optional.of(new PushNotificationConfig(url, token, schemes, credentials));
  }
}
