/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_WEBHOOK_NOT_CONFIGURED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.api.error.ConnectorException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class A2aWebhookCallbackSettingsTest {

  private static final String BASE_URL = "https://connectors.example.com/inbound";

  @Test
  void derivesTheSameCredentialsForTheSameSecretAndWebhookId() {
    final var first = new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("hook");
    final var second = new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("hook");

    assertThat(first.password()).isEqualTo(second.password());
    assertThat(first.token()).isEqualTo(second.token());
    assertThat(first.username()).isEqualTo("a2a");
  }

  @Test
  void derivesOtherCredentialsForAnotherWebhookIdOrSecret() {
    final var base = new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("hook");
    final var otherId =
        new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("other-hook");
    final var otherSecret =
        new A2aWebhookCallbackSettings(BASE_URL, "secret-2").credentialsFor("hook");

    assertThat(otherId.password()).isNotEqualTo(base.password());
    assertThat(otherSecret.password()).isNotEqualTo(base.password());
  }

  @Test
  void passwordAndTokenAreDifferentValues() {
    final var credentials =
        new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("hook");

    assertThat(credentials.password()).isNotEqualTo(credentials.token());
    assertThat(credentials.password()).doesNotContain("secret-1");
  }

  @Test
  void encodesTheBasicCredentialsOfUsernameAndPassword() {
    final var credentials =
        new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("hook");

    assertThat(
            new String(
                Base64.getDecoder().decode(credentials.basicCredentials()), StandardCharsets.UTF_8))
        .isEqualTo("a2a:" + credentials.password());
  }

  @Test
  void buildsTheUrlFromTheBaseUrlAndTheWebhookId() {
    assertThat(new A2aWebhookCallbackSettings(BASE_URL, "s").urlFor("hook"))
        .isEqualTo(BASE_URL + "/hook");
    assertThat(new A2aWebhookCallbackSettings(BASE_URL + "/", "s").urlFor("hook"))
        .isEqualTo(BASE_URL + "/hook");
  }

  @Test
  void failsWithAClearErrorWhenTheSecretIsMissing() {
    final var settings = new A2aWebhookCallbackSettings(BASE_URL, "  ");

    assertThat(settings.hasSecret()).isFalse();
    assertThatThrownBy(() -> settings.credentialsFor("hook"))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(ERROR_CODE_A2A_CLIENT_WEBHOOK_NOT_CONFIGURED))
        .hasMessageContaining("webhook.secret");
  }

  @Test
  void failsWithAClearErrorWhenTheBaseUrlIsMissing() {
    assertThatThrownBy(() -> new A2aWebhookCallbackSettings(null, "s").urlFor("hook"))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(ERROR_CODE_A2A_CLIENT_WEBHOOK_NOT_CONFIGURED))
        .hasMessageContaining("webhook.base-url");
  }

  @Test
  void neverPrintsThePasswordOrTheToken() {
    final var credentials =
        new A2aWebhookCallbackSettings(BASE_URL, "secret-1").credentialsFor("hook");

    assertThat(credentials.toString()).doesNotContain(credentials.password(), credentials.token());
  }
}
