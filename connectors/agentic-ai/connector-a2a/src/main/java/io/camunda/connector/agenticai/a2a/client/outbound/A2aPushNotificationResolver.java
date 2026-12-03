/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound;

import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientConfig.PushNotificationConfig;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode.Webhook;
import java.util.List;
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

  /**
   * The push notification configuration of a webhook. The Webhook ID builds the callback URL and
   * the credentials. An explicit URL, token, scheme list, or credentials replaces the derived
   * value, and the runtime secret is read only when a derived value is needed.
   */
  public PushNotificationConfig resolve(Webhook webhook) {
    final var webhookId = webhook.webhookId();

    final var url =
        StringUtils.isNotBlank(webhook.webhookUrl())
            ? webhook.webhookUrl()
            : settings.urlFor(webhookId);

    final var explicitToken = StringUtils.isNotBlank(webhook.token());
    final var explicitCredentials = StringUtils.isNotBlank(webhook.credentials());
    final var token = explicitToken ? webhook.token() : settings.credentialsFor(webhookId).token();
    final var credentials =
        explicitCredentials
            ? webhook.credentials()
            : settings.credentialsFor(webhookId).basicCredentials();

    // the derived credentials are Basic credentials, so the scheme needs no entry of the modeler
    final List<String> schemes =
        !webhook.authenticationSchemes().isEmpty()
            ? webhook.authenticationSchemes()
            : (!explicitCredentials ? List.of("Basic") : List.of());

    return new PushNotificationConfig(url, token, schemes, credentials);
  }
}
