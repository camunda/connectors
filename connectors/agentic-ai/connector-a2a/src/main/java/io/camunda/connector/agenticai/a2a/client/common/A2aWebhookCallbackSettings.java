/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_WEBHOOK_NOT_CONFIGURED;

import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aWebhookCallbackProperties;
import io.camunda.connector.api.error.ConnectorException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * Builds the callback URL and the callback credentials for a Webhook ID.
 *
 * <p>The outbound connector hands the credentials to the remote agent, and the webhook connector
 * recomputes them to verify each callback. Both derive them from the same runtime secret, so a
 * modeler never types a credential.
 */
public class A2aWebhookCallbackSettings {

  public static final String USERNAME = "a2a";

  private static final String HMAC_ALGORITHM = "HmacSHA256";

  private final @Nullable String baseUrl;
  private final @Nullable String secret;

  public A2aWebhookCallbackSettings(@Nullable String baseUrl, @Nullable String secret) {
    this.baseUrl = blankToNull(baseUrl);
    this.secret = blankToNull(secret);
  }

  public A2aWebhookCallbackSettings(A2aWebhookCallbackProperties properties) {
    this(properties.baseUrl(), properties.secret());
  }

  /** Settings without a base URL and a secret, so that no credentials can be derived. */
  public static A2aWebhookCallbackSettings unconfigured() {
    return new A2aWebhookCallbackSettings(null, null);
  }

  public boolean hasSecret() {
    return secret != null;
  }

  /** The callback URL of the webhook with the given ID. */
  public String urlFor(String webhookId) {
    if (baseUrl == null) {
      throw notConfigured(
          "The webhook base URL is not configured. Set"
              + " camunda.connector.agenticai.a2a.client.webhook.base-url, or enter a webhook URL.");
    }
    final var base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    return base + "/" + webhookId;
  }

  /** The callback credentials of the webhook with the given ID. */
  public Credentials credentialsFor(String webhookId) {
    if (secret == null) {
      throw notConfigured(
          "The webhook secret is not configured. Set"
              + " camunda.connector.agenticai.a2a.client.webhook.secret, or enter the credentials.");
    }
    return new Credentials(
        USERNAME,
        hmac(secret, "a2a-webhook-password:" + webhookId),
        hmac(secret, "a2a-webhook-token:" + webhookId));
  }

  private static String hmac(String key, String message) {
    try {
      final var mac = Mac.getInstance(HMAC_ALGORITHM);
      mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
      return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("Could not derive the webhook credentials", e);
    }
  }

  private static ConnectorException notConfigured(String message) {
    return new ConnectorException(ERROR_CODE_A2A_CLIENT_WEBHOOK_NOT_CONFIGURED, message);
  }

  private static @Nullable String blankToNull(@Nullable String value) {
    return value == null || value.isBlank() ? null : value;
  }

  public record Credentials(String username, String password, String token) {

    /** The value that the remote agent sends after {@code Basic} in the authorization header. */
    public String basicCredentials() {
      return Base64.getEncoder()
          .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
      return "Credentials{username='" + username + "', password=[REDACTED], token=[REDACTED]}";
    }
  }
}
