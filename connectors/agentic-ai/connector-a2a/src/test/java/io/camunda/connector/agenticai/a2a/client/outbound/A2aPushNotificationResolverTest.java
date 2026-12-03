/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode.Webhook;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import org.junit.jupiter.api.Test;

class A2aPushNotificationResolverTest {

  private static final String BASE_URL = "https://connectors.example.com/inbound";

  private final A2aWebhookCallbackSettings settings =
      new A2aWebhookCallbackSettings(BASE_URL, "secret-1");
  private final A2aPushNotificationResolver resolver = new A2aPushNotificationResolver(settings);

  @Test
  void failsWithoutABaseUrlAndAWebhookUrl() {
    final var unconfigured = A2aPushNotificationResolver.unconfigured();
    final var webhook = new Webhook("hook", null, null, null, null);

    assertThatThrownBy(() -> unconfigured.resolve(webhook))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("base-url");
  }

  @Test
  void buildsUrlTokenAndCredentialsFromTheWebhookId() {
    final var config = resolver.resolve(new Webhook("hook", null, null, null, null));
    final var derived = settings.credentialsFor("hook");

    assertThat(config.url()).isEqualTo(BASE_URL + "/hook");
    assertThat(config.token()).isEqualTo(derived.token());
    assertThat(config.credentials()).isEqualTo(derived.basicCredentials());
    assertThat(config.authSchemes()).containsExactly("Basic");
  }

  @Test
  void aWebhookUrlReplacesTheDerivedUrlOnly() {
    final var config =
        resolver.resolve(new Webhook("hook", "https://proxy.example.com/hook", null, null, null));
    final var derived = settings.credentialsFor("hook");

    assertThat(config.url()).isEqualTo("https://proxy.example.com/hook");
    assertThat(config.token()).isEqualTo(derived.token());
  }

  @Test
  void explicitTokenAndCredentialsReplaceTheDerivedOnes() {
    final var config =
        resolver.resolve(
            new Webhook("hook", null, "my-token", List.of("Bearer"), "my-credentials"));

    assertThat(config.token()).isEqualTo("my-token");
    assertThat(config.credentials()).isEqualTo("my-credentials");
    assertThat(config.authSchemes()).containsExactly("Bearer");
  }

  @Test
  void explicitValuesNeedNoRuntimeSecret() {
    final var config =
        A2aPushNotificationResolver.unconfigured()
            .resolve(
                new Webhook(
                    "hook",
                    "https://hooks.example.com/a2a",
                    "my-token",
                    List.of("Bearer"),
                    "my-credentials"));

    assertThat(config.url()).isEqualTo("https://hooks.example.com/a2a");
    assertThat(config.token()).isEqualTo("my-token");
    assertThat(config.credentials()).isEqualTo("my-credentials");
    assertThat(config.authSchemes()).containsExactly("Bearer");
  }

  @Test
  void failsWhenAWebhookIdHasNoRuntimeSecret() {
    final var unconfigured = A2aPushNotificationResolver.unconfigured();
    final var withWebhookId =
        new Webhook("hook", "https://hooks.example.com/a2a", null, null, null);

    assertThatThrownBy(() -> unconfigured.resolve(withWebhookId))
        .isInstanceOf(ConnectorException.class)
        .hasMessageContaining("webhook.secret");
  }
}
