/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.inbound.webhook;

import static io.camunda.connector.inbound.signature.HMACSwitchCustomerChoice.disabled;
import static io.camunda.connector.inbound.signature.HMACSwitchCustomerChoice.enabled;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.common.net.HttpHeaders;
import com.google.common.net.MediaType;
import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.A2aWebhookCallbackSettings;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus.TaskState;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClient;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotification;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotificationParser;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.inbound.InboundConnectorContext;
import io.camunda.connector.api.inbound.webhook.MappedHttpRequest;
import io.camunda.connector.api.inbound.webhook.WebhookConnectorException;
import io.camunda.connector.api.inbound.webhook.WebhookConnectorException.WebhookSecurityException;
import io.camunda.connector.api.inbound.webhook.WebhookProcessingPayload;
import io.camunda.connector.inbound.signature.HMACAlgoCustomerChoice;
import io.camunda.connector.inbound.utils.HttpMethods;
import io.camunda.connector.runtime.test.inbound.InboundConnectorContextBuilder;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class A2aClientWebhookExecutableTest {

  private static final String HMAC_HEADER = "HMAC-Signature-Header";
  private static final String TASK_JSON =
      """
      {
        "kind": "task",
        "id": "task-123",
        "contextId": "ctx-123",
        "status": {
          "state": "completed"
        },
        "metadata": {
          "key1": "value1",
          "key2": "value2"
        },
        "artifacts": [],
        "history": []
      }
      """;

  private A2aClientWebhookExecutable webhookExecutable;
  private A2aTaskNotificationParser taskNotificationParser;
  private A2aAgentCardFetcher agentCardFetcher;
  private A2aSdkClientFactory clientFactory;

  @BeforeEach
  void beforeEach() {
    taskNotificationParser = mock(A2aTaskNotificationParser.class);
    agentCardFetcher = mock(A2aAgentCardFetcher.class);
    clientFactory = mock(A2aSdkClientFactory.class);
    webhookExecutable =
        new A2aClientWebhookExecutable(taskNotificationParser, agentCardFetcher, clientFactory);

    lenient()
        .when(taskNotificationParser.parse(any(byte[].class)))
        .thenReturn(
            new A2aTaskNotification.TaskNotification(
                new A2aTask(
                    "task-123",
                    "ctx-123",
                    new A2aTaskStatus(TaskState.WORKING, null, null),
                    Map.of("key1", "value1", "key2", "value2"),
                    List.of(),
                    List.of())));
  }

  @Test
  void triggerWebhook_ValidA2aTask_ReturnsMappedRequest() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context", "a2aWebhookContext",
                        "clientResponse", "=task",
                        "auth", Map.of("type", "NONE"))))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(Map.of(HttpHeaders.CONTENT_TYPE, MediaType.JSON_UTF_8.toString()));
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);
    var result = webhookExecutable.triggerWebhook(payload);

    assertThat(result).isNotNull();
    assertThat(result.request()).isNotNull();
    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
    A2aTask resultTask = (A2aTask) result.request().body();
    assertThat(resultTask.id()).isEqualTo("task-123");
    assertThat(resultTask.contextId()).isEqualTo("ctx-123");
  }

  @Test
  void triggerWebhook_InvalidJson_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context", "a2aWebhookContext",
                        "clientResponse", "=task",
                        "auth", Map.of("type", "NONE"))))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.rawBody()).thenReturn("invalid json".getBytes(StandardCharsets.UTF_8));
    when(taskNotificationParser.parse(any(byte[].class)))
        .thenThrow(new IllegalArgumentException("Invalid A2A task notification"));

    webhookExecutable.activate(ctx);

    assertThatThrownBy(() -> webhookExecutable.triggerWebhook(payload))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void triggerWebhook_afterFailedActivation_rejectsCleanlyInsteadOfNpe() {
    // A v0-shaped JWT webhook missing the now-required issuer/audience fails to activate.
    // Regression mirroring HttpWebhookExecutableTest: a request against the never-activated
    // executable must not NPE on the null props/authChecker/hmacVerifier left by the aborted
    // activate().
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of(
                            "type",
                            "JWT",
                            "jwt",
                            Map.of("jwkUrl", "https://example.com/.well-known/jwks.json")))))
            .build();
    assertThat(catchException(() -> webhookExecutable.activate(ctx))).isNotNull();
    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);

    var exception = catchException(() -> webhookExecutable.triggerWebhook(payload));

    assertThat(exception).isInstanceOf(WebhookConnectorException.class);
    assertThat(((WebhookConnectorException) exception).getStatusCode()).isEqualTo(503);
  }

  @Test
  void triggerWebhook_HmacEnabled_ValidSignature_Success() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name())))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HMAC_HEADER,
                "82874661fa330e9fa686ab66f78bad7dd198cdb1812e6fe84e7e83c1735501e1"));
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);
    var result = webhookExecutable.triggerWebhook(payload);

    assertThat(result).isNotNull();
    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  @Test
  void triggerWebhook_HmacEnabled_InvalidSignature_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name())))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HMAC_HEADER,
                "invalid-signature"));
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);

    var exception = catchException(() -> webhookExecutable.triggerWebhook(payload));

    assertThat(exception).isInstanceOf(WebhookSecurityException.class);
    assertThat(exception).hasMessageContaining("HMAC signature check didn't pass");
  }

  @Test
  void activate_HmacTimestampScopeWithoutHeaderConfigured_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]")))
            // hmacTimestampHeader intentionally omitted
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class);
  }

  @Test
  void activate_HmacTimestampHeaderMatchesSignatureHeader_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        HMAC_HEADER.toLowerCase())))
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("must be different");
  }

  @Test
  void activate_HmacToleranceZeroOrNegative_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp",
                        "hmacTolerance",
                        "PT0S")))
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class);
  }

  @Test
  void activate_HmacToleranceMalformed_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp",
                        "hmacTolerance",
                        "300")))
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class);
  }

  @Test
  void activate_HmacToleranceWithFractionalSeconds_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp",
                        "hmacTolerance",
                        "PT0.5S")))
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("whole-second duration");
  }

  @Test
  void activate_HmacToleranceIgnoredWhenHmacDisabled_DoesNotFailDeployment() {
    // The tolerance field is only meaningful (and only shown in the Modeler) while HMAC is
    // enabled; a leftover invalid value from a previous configuration must not block activation
    // once HMAC is switched off.
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        disabled.name(),
                        "hmacTolerance",
                        "PT0S")))
            .build();

    assertThat(catchException(() -> webhookExecutable.activate(ctx))).isNull();
  }

  @Test
  void activate_HmacToleranceIgnoredWhenTimestampScopeNotSelected_DoesNotFailDeployment() {
    // Same rationale as the HMAC-disabled case above, but for HMAC enabled with a scope that
    // doesn't include 'timestamp' (e.g. after switching back to the default 'body' scope): the
    // tolerance value is still irrelevant and a leftover invalid one must not block activation.
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\"]",
                        "hmacTolerance",
                        "PT0S")))
            .build();

    assertThat(catchException(() -> webhookExecutable.activate(ctx))).isNull();
  }

  @Test
  void activate_UnsupportedHmacScopeCombination_ThrowsException() {
    // [timestamp, url] strips down to [url] alone, which the encoding-strategy factory has no
    // strategy for — must fail at activation, not on every incoming request.
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"timestamp\",\"url\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp")))
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class);
  }

  @Test
  void activate_EmptyHmacScopes_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[]")))
            .build();

    assertThatThrownBy(() -> webhookExecutable.activate(ctx))
        .isInstanceOf(ConnectorInputException.class);
  }

  @Test
  void activate_UnsupportedHmacScopeCombinationIgnoredWhenHmacDisabled_DoesNotFailDeployment() {
    // The same combination must not block activation when HMAC is disabled entirely — the scope
    // configuration is then irrelevant, matching the other HMAC-disabled passthrough cases above.
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        disabled.name(),
                        "hmacScopes",
                        "=[\"timestamp\",\"url\"]")))
            .build();

    assertThat(catchException(() -> webhookExecutable.activate(ctx))).isNull();
  }

  @Test
  void triggerWebhook_HmacTimestampWithinTolerance_Success()
      throws NoSuchAlgorithmException, InvalidKeyException {
    long now = Instant.now().getEpochSecond();
    String timestamp = Long.toString(now);
    byte[] body = TASK_JSON.getBytes(StandardCharsets.UTF_8);
    String signature = hmacHex("mySecret123", timestamp, body);

    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp")))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HMAC_HEADER,
                signature,
                "X-HMAC-Timestamp",
                timestamp));
    when(payload.rawBody()).thenReturn(body);

    webhookExecutable.activate(ctx);
    var result = webhookExecutable.triggerWebhook(payload);

    assertThat(result).isNotNull();
    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  @Test
  void triggerWebhook_HmacTimestampStale_ThrowsException()
      throws NoSuchAlgorithmException, InvalidKeyException {
    // an hour old; well outside the default 300-second tolerance
    long staleTimestamp = Instant.now().getEpochSecond() - 3600;
    String timestamp = Long.toString(staleTimestamp);
    byte[] body = TASK_JSON.getBytes(StandardCharsets.UTF_8);
    String signature = hmacHex("mySecret123", timestamp, body);

    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp")))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HMAC_HEADER,
                signature,
                "X-HMAC-Timestamp",
                timestamp));
    when(payload.rawBody()).thenReturn(body);

    webhookExecutable.activate(ctx);

    var exception = catchException(() -> webhookExecutable.triggerWebhook(payload));

    assertThat(exception).isInstanceOf(WebhookSecurityException.class);
  }

  @Test
  void triggerWebhook_HmacTimestampMissing_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        enabled.name(),
                        "hmacSecret",
                        "mySecret123",
                        "hmacHeader",
                        HMAC_HEADER,
                        "hmacAlgorithm",
                        HMACAlgoCustomerChoice.sha_256.name(),
                        "hmacScopes",
                        "=[\"body\",\"timestamp\"]",
                        "hmacTimestampHeader",
                        "X-HMAC-Timestamp")))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HMAC_HEADER,
                "82874661fa330e9fa686ab66f78bad7dd198cdb1812e6fe84e7e83c1735501e1"));
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);

    var exception = catchException(() -> webhookExecutable.triggerWebhook(payload));

    assertThat(exception).isInstanceOf(WebhookSecurityException.class);
  }

  private static String hmacHex(String secret, String timestamp, byte[] body)
      throws NoSuchAlgorithmException, InvalidKeyException {
    byte[] timestampPrefix = (timestamp + ":").getBytes(StandardCharsets.UTF_8);
    byte[] bytesToSign = new byte[timestampPrefix.length + body.length];
    System.arraycopy(timestampPrefix, 0, bytesToSign, 0, timestampPrefix.length);
    System.arraycopy(body, 0, bytesToSign, timestampPrefix.length, body.length);

    Mac mac = Mac.getInstance(HMACAlgoCustomerChoice.sha_256.getAlgoReference());
    mac.init(
        new SecretKeySpec(
            secret.getBytes(StandardCharsets.UTF_8),
            HMACAlgoCustomerChoice.sha_256.getAlgoReference()));
    return HexFormat.of().formatHex(mac.doFinal(bytesToSign));
  }

  @Test
  void triggerWebhook_HmacDisabled_NoSignatureValidation() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "NONE"),
                        "shouldValidateHmac",
                        disabled.name())))
            .build();

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(Map.of(HttpHeaders.CONTENT_TYPE, MediaType.JSON_UTF_8.toString()));
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);
    var result = webhookExecutable.triggerWebhook(payload);

    assertThat(result).isNotNull();
    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  @Test
  void triggerWebhook_BasicAuth_ValidCredentials_Success() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "BASIC", "username", "user", "password", "pass"))))
            .build();

    String basicAuth = "Basic " + Base64.getEncoder().encodeToString("user:pass".getBytes());

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HttpHeaders.AUTHORIZATION,
                basicAuth));
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);
    var result = webhookExecutable.triggerWebhook(payload);

    assertThat(result).isNotNull();
    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  @Test
  void triggerWebhook_BasicAuth_InvalidCredentials_ThrowsException() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context",
                        "a2aWebhookContext",
                        "clientResponse",
                        "=task",
                        "auth",
                        Map.of("type", "BASIC", "username", "user", "password", "pass"))))
            .build();

    String basicAuth = "Basic " + Base64.getEncoder().encodeToString("wrong:creds".getBytes());

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.headers())
        .thenReturn(
            Map.of(
                HttpHeaders.CONTENT_TYPE,
                MediaType.JSON_UTF_8.toString(),
                HttpHeaders.AUTHORIZATION,
                basicAuth));

    webhookExecutable.activate(ctx);

    var exception = catchException(() -> webhookExecutable.triggerWebhook(payload));

    assertThat(exception).isInstanceOf(WebhookSecurityException.class);
  }

  @Test
  void triggerWebhook_WithHeadersAndParams_PassedToResult() {
    InboundConnectorContext ctx =
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context", "a2aWebhookContext",
                        "clientResponse", "=task",
                        "auth", Map.of("type", "NONE"))))
            .build();

    Map<String, String> headers =
        Map.of(
            HttpHeaders.CONTENT_TYPE,
            MediaType.JSON_UTF_8.toString(),
            "X-Custom-Header",
            "customValue");
    Map<String, String> params = Map.of("param1", "value1", "param2", "value2");

    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    when(payload.headers()).thenReturn(headers);
    when(payload.params()).thenReturn(params);
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));

    webhookExecutable.activate(ctx);
    var result = webhookExecutable.triggerWebhook(payload);

    assertThat(result).isNotNull();
    MappedHttpRequest request = result.request();
    assertThat(request.headers()).isEqualTo(headers);
    assertThat(request.params()).isEqualTo(params);
  }

  // --- every push event of a 1.0 agent

  private static final Map<String, Object> CONNECTION =
      Map.of(
          "url",
          "https://agent.example.com",
          "authentication",
          Map.of("type", "bearer", "token", "agent-token"));

  private InboundConnectorContext activeContextWithConnection() {
    return InboundConnectorContextBuilder.create()
        .properties(
            Map.of(
                "inbound",
                Map.of(
                    "context",
                    "a2aWebhookContext",
                    "clientResponse",
                    "=task",
                    "connection",
                    CONNECTION,
                    "auth",
                    Map.of("type", "NONE"))))
        .build();
  }

  private WebhookProcessingPayload anyPayload() {
    WebhookProcessingPayload payload = mock(WebhookProcessingPayload.class);
    when(payload.headers()).thenReturn(Map.of());
    when(payload.rawBody()).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
    return payload;
  }

  private void pushes(A2aTaskNotification notification) {
    when(taskNotificationParser.parse(any(byte[].class))).thenReturn(notification);
  }

  private static A2aTaskStatus status(TaskState state) {
    return new A2aTaskStatus(state, null, null);
  }

  @Test
  void aWorkingStatusUpdateIsNotLoadedAndStaysNonFinal() {
    pushes(
        new A2aTaskNotification.StatusUpdateNotification("t-1", "c-1", status(TaskState.WORKING)));
    webhookExecutable.activate(activeContextWithConnection());

    var body = (A2aTask) webhookExecutable.triggerWebhook(anyPayload()).request().body();

    assertThat(body.id()).isEqualTo("t-1");
    assertThat(body.status().state()).isEqualTo(TaskState.WORKING);
    org.mockito.Mockito.verifyNoInteractions(agentCardFetcher, clientFactory);
  }

  @Test
  void aFinalStatusUpdateLoadsTheFullTaskWithTheArtifacts() {
    final var fullTask =
        A2aTask.builder()
            .id("t-1")
            .contextId("c-1")
            .status(status(TaskState.COMPLETED))
            .artifacts(List.of())
            .build();
    final var card = new A2aSdkAgentCard(mock(org.a2aproject.sdk.spec.AgentCard.class));
    final var client = mock(A2aSdkClient.class);
    when(agentCardFetcher.fetchAgentCardRaw(any())).thenReturn(card);
    when(clientFactory.buildClient(any(), any(), any())).thenReturn(client);
    when(client.getTask("t-1", 3)).thenReturn(fullTask);
    pushes(
        new A2aTaskNotification.StatusUpdateNotification(
            "t-1", "c-1", status(TaskState.COMPLETED)));
    webhookExecutable.activate(activeContextWithConnection());

    var body = (A2aTask) webhookExecutable.triggerWebhook(anyPayload()).request().body();

    assertThat(body).isSameAs(fullTask);
    org.mockito.Mockito.verify(agentCardFetcher)
        .fetchAgentCardRaw(
            org.mockito.ArgumentMatchers.argThat(c ->
                "https://agent.example.com".equals(c.url())
                    && c.authentication()
                        instanceof
                        io.camunda.connector.agenticai.a2a.client.common.model.auth
                            .BearerAuthentication));
  }

  @Test
  void anInterruptedStatusUpdateLoadsTheTaskToo() {
    final var fullTask =
        A2aTask.builder()
            .id("t-1")
            .contextId("c-1")
            .status(status(TaskState.AUTH_REQUIRED))
            .build();
    final var client = mock(A2aSdkClient.class);
    when(agentCardFetcher.fetchAgentCardRaw(any()))
        .thenReturn(new A2aSdkAgentCard(mock(org.a2aproject.sdk.spec.AgentCard.class)));
    when(clientFactory.buildClient(any(), any(), any())).thenReturn(client);
    when(client.getTask("t-1", 3)).thenReturn(fullTask);
    pushes(
        new A2aTaskNotification.StatusUpdateNotification(
            "t-1", "c-1", status(TaskState.AUTH_REQUIRED)));
    webhookExecutable.activate(activeContextWithConnection());

    assertThat(webhookExecutable.triggerWebhook(anyPayload()).request().body()).isSameAs(fullTask);
  }

  @Test
  void whenTheTaskCannotBeLoadedTheStatusIsCorrelatedWithAMarkerAfterBoundedRetries() {
    when(agentCardFetcher.fetchAgentCardRaw(any())).thenThrow(new RuntimeException("agent down"));
    pushes(
        new A2aTaskNotification.StatusUpdateNotification(
            "t-1", "c-1", status(TaskState.COMPLETED)));
    webhookExecutable.activate(activeContextWithConnection());

    var body = (A2aTask) webhookExecutable.triggerWebhook(anyPayload()).request().body();

    assertThat(body.id()).isEqualTo("t-1");
    assertThat(body.status().state()).isEqualTo(TaskState.COMPLETED);
    assertThat(body.metadata())
        .containsEntry(A2aClientWebhookExecutable.ARTIFACTS_MISSING_KEY, true);
    org.mockito.Mockito.verify(agentCardFetcher, org.mockito.Mockito.times(3))
        .fetchAgentCardRaw(any());
  }

  @Test
  void withoutAServerUrlTheStatusIsCorrelatedWithoutLoading() {
    pushes(
        new A2aTaskNotification.StatusUpdateNotification(
            "t-1", "c-1", status(TaskState.COMPLETED)));
    webhookExecutable.activate(
        InboundConnectorContextBuilder.create()
            .properties(
                Map.of(
                    "inbound",
                    Map.of(
                        "context", "a2aWebhookContext",
                        "clientResponse", "=task",
                        "auth", Map.of("type", "NONE"))))
            .build());

    var body = (A2aTask) webhookExecutable.triggerWebhook(anyPayload()).request().body();

    assertThat(body.status().state()).isEqualTo(TaskState.COMPLETED);
    assertThat(body.metadata())
        .containsEntry(A2aClientWebhookExecutable.ARTIFACTS_MISSING_KEY, true);
    org.mockito.Mockito.verifyNoInteractions(agentCardFetcher, clientFactory);
  }

  @Test
  void aConfigurationErrorFailsThePushAndIsNotRetried() {
    when(agentCardFetcher.fetchAgentCardRaw(any()))
        .thenThrow(
            new io.camunda.connector.api.error.ConnectorException(
                "A2A_CLIENT_AGENT_CARD_HOST_MISMATCH", "host differs"));
    pushes(
        new A2aTaskNotification.StatusUpdateNotification(
            "t-1", "c-1", status(TaskState.COMPLETED)));
    webhookExecutable.activate(activeContextWithConnection());

    assertThatThrownBy(() -> webhookExecutable.triggerWebhook(anyPayload()))
        .isInstanceOf(io.camunda.connector.api.error.ConnectorException.class)
        .hasMessageContaining("host differs");
    org.mockito.Mockito.verify(agentCardFetcher, org.mockito.Mockito.times(1))
        .fetchAgentCardRaw(any());
  }

  @Test
  void anArtifactUpdateIsAcknowledgedAsANonFinalTask() {
    pushes(new A2aTaskNotification.ArtifactUpdateNotification("t-1", "c-1"));
    webhookExecutable.activate(activeContextWithConnection());

    var body = (A2aTask) webhookExecutable.triggerWebhook(anyPayload()).request().body();

    assertThat(body.id()).isEqualTo("t-1");
    assertThat(body.status().state().isSubmittedOrWorking()).isTrue();
  }

  @Test
  void aMessageIsCorrelatedAsAMessage() {
    final var message =
        io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage.builder()
            .role(
                io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage.Role.AGENT)
            .messageId("m-1")
            .contextId("c-1")
            .contents(List.of())
            .build();
    pushes(new A2aTaskNotification.MessageNotification(message));
    webhookExecutable.activate(activeContextWithConnection());

    assertThat(webhookExecutable.triggerWebhook(anyPayload()).request().body()).isSameAs(message);
  }

  @Test
  void triggerWebhook_RuntimeSecretAndAuthNone_RejectsRequestWithoutDerivedCredentials() {
    final var executable = executableWithRuntimeSecret();
    executable.activate(contextWithAuth(Map.of("type", "NONE")));

    assertThatThrownBy(() -> executable.triggerWebhook(payloadWithAuthorization(null)))
        .isInstanceOf(WebhookConnectorException.class);
    assertThatThrownBy(() ->
            executable.triggerWebhook(
                payloadWithAuthorization(
                    "Basic "
                        + Base64.getEncoder()
                            .encodeToString("a2a:wrong".getBytes(StandardCharsets.UTF_8)))))
        .isInstanceOf(WebhookConnectorException.class);
  }

  @Test
  void triggerWebhook_RuntimeSecretAndAuthNone_AcceptsDerivedCredentials() {
    final var executable = executableWithRuntimeSecret();
    executable.activate(contextWithAuth(Map.of("type", "NONE")));
    final var derived =
        new A2aWebhookCallbackSettings(null, RUNTIME_SECRET).credentialsFor("a2aWebhookContext");

    final var result =
        executable.triggerWebhook(payloadWithAuthorization("Basic " + derived.basicCredentials()));

    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  @Test
  void triggerWebhook_RuntimeSecretIsForAnotherWebhookId_RejectsDerivedCredentials() {
    final var executable = executableWithRuntimeSecret();
    executable.activate(contextWithAuth(Map.of("type", "NONE")));
    final var derivedForOtherId =
        new A2aWebhookCallbackSettings(null, RUNTIME_SECRET).credentialsFor("another-webhook");

    assertThatThrownBy(() ->
            executable.triggerWebhook(
                payloadWithAuthorization("Basic " + derivedForOtherId.basicCredentials())))
        .isInstanceOf(WebhookConnectorException.class);
  }

  @Test
  void triggerWebhook_RuntimeSecretAndExplicitBasicAuth_UsesTheExplicitCredentials() {
    final var executable = executableWithRuntimeSecret();
    executable.activate(
        contextWithAuth(Map.of("type", "BASIC", "username", "user1", "password", "pass123")));

    final var result =
        executable.triggerWebhook(
            payloadWithAuthorization(
                "Basic "
                    + Base64.getEncoder()
                        .encodeToString("user1:pass123".getBytes(StandardCharsets.UTF_8))));

    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  @Test
  void triggerWebhook_NoRuntimeSecretAndAuthNone_AcceptsRequestsWithoutCredentials() {
    webhookExecutable.activate(contextWithAuth(Map.of("type", "NONE")));

    final var result = webhookExecutable.triggerWebhook(payloadWithAuthorization(null));

    assertThat(result.request().body()).isInstanceOf(A2aTask.class);
  }

  private static final String RUNTIME_SECRET = "runtime-secret";

  private A2aClientWebhookExecutable executableWithRuntimeSecret() {
    return new A2aClientWebhookExecutable(
        taskNotificationParser,
        agentCardFetcher,
        clientFactory,
        new A2aWebhookCallbackSettings(null, RUNTIME_SECRET));
  }

  private static InboundConnectorContext contextWithAuth(Map<String, Object> auth) {
    return InboundConnectorContextBuilder.create()
        .properties(
            Map.of(
                "inbound",
                Map.of("context", "a2aWebhookContext", "clientResponse", "=task", "auth", auth)))
        .build();
  }

  private static WebhookProcessingPayload payloadWithAuthorization(String authorization) {
    final var payload = mock(WebhookProcessingPayload.class);
    when(payload.method()).thenReturn(HttpMethods.post.name());
    final var headers = new java.util.HashMap<String, String>();
    headers.put(HttpHeaders.CONTENT_TYPE, MediaType.JSON_UTF_8.toString());
    if (authorization != null) {
      headers.put(HttpHeaders.AUTHORIZATION, authorization);
    }
    when(payload.headers()).thenReturn(headers);
    when(payload.rawBody()).thenReturn(TASK_JSON.getBytes(StandardCharsets.UTF_8));
    return payload;
  }
}
