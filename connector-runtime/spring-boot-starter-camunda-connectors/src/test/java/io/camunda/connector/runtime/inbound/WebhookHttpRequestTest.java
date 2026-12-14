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
package io.camunda.connector.runtime.inbound;

import static io.camunda.connector.runtime.inbound.BaseWebhookTest.webhookDefinition;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.client.CamundaClient;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.inbound.CorrelationResult;
import io.camunda.connector.api.inbound.webhook.MappedHttpRequest;
import io.camunda.connector.api.inbound.webhook.WebhookConnectorExecutable;
import io.camunda.connector.api.inbound.webhook.WebhookHttpResponse;
import io.camunda.connector.api.inbound.webhook.WebhookProcessingPayload;
import io.camunda.connector.api.inbound.webhook.WebhookResult;
import io.camunda.connector.api.inbound.webhook.WebhookResultContext;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentMetadataModel;
import io.camunda.connector.document.jackson.DocumentReferenceModel.CamundaDocumentReferenceModel;
import io.camunda.connector.runtime.app.TestConnectorRuntimeApplication;
import io.camunda.connector.runtime.core.inbound.ExecutableId;
import io.camunda.connector.runtime.core.inbound.InboundConnectorContextImpl;
import io.camunda.connector.runtime.core.inbound.activitylog.ActivityLogRegistry;
import io.camunda.connector.runtime.core.inbound.correlation.InboundCorrelationHandler;
import io.camunda.connector.runtime.core.outbound.OutboundConnectorFactory;
import io.camunda.connector.runtime.core.secret.SecretProviderAggregator;
import io.camunda.connector.runtime.inbound.executable.RegisteredExecutable;
import io.camunda.connector.runtime.inbound.webhook.WebhookConnectorRegistry;
import io.camunda.connector.validation.impl.DefaultValidationProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Sends a webhook request through the embedded web server. The Spring Boot 4 starter module also
 * runs this test, with Tomcat 11 and Spring MVC of Spring Boot 4.
 */
@SpringBootTest(
    classes = TestConnectorRuntimeApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "camunda.connector.webhook.enabled=true",
      "camunda.connector.polling.enabled=false",
    })
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WebhookHttpRequestTest {

  @MockitoBean private CamundaClient camundaClient;

  @MockitoBean private OutboundConnectorFactory outboundConnectorFactory;

  @MockitoBean private InboundCorrelationHandler correlationHandler;

  @Autowired private WebhookConnectorRegistry webhookConnectorRegistry;

  @Autowired private SecretProviderAggregator secretProvider;

  @Autowired private ObjectMapper mapper;

  @LocalServerPort private int port;

  @BeforeEach
  void beforeEach() {
    webhookConnectorRegistry.reset();
    when(correlationHandler.correlate(anyList(), any()))
        .thenReturn(new CorrelationResult.Success.ProcessInstanceCreated(null, 1L, "<default>"));
  }

  @Test
  void shouldPassLowerCaseHeadersAndReturnJsonResponse() throws Exception {
    var executable = mock(WebhookConnectorExecutable.class);
    var webhookResult = mock(WebhookResult.class);
    when(webhookResult.request()).thenReturn(new MappedHttpRequest(Map.of(), Map.of(), Map.of()));
    Function<WebhookResultContext, WebhookHttpResponse> response =
        ctx -> WebhookHttpResponse.ok(Map.of("received", true));
    when(webhookResult.response()).thenReturn(response);
    ArgumentCaptor<WebhookProcessingPayload> payloadCaptor =
        ArgumentCaptor.forClass(WebhookProcessingPayload.class);
    when(executable.triggerWebhook(payloadCaptor.capture())).thenReturn(webhookResult);
    registerWebhook("jsonPath", executable);

    var request =
        HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + port + "/inbound/jsonPath"))
            .header("Content-Type", "application/json")
            .header("X-Custom-Header", "custom value")
            .POST(HttpRequest.BodyPublishers.ofString("{\"key\":\"value\"}"))
            .build();
    var httpResponse =
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

    assertThat(httpResponse.statusCode()).isEqualTo(200);
    assertThat(mapper.readTree(httpResponse.body()).get("received").asBoolean()).isTrue();
    var payload = payloadCaptor.getValue();
    // Tomcat 11 keeps the original case of header names. The runtime must use lower case.
    assertThat(List.copyOf(payload.headers().keySet()))
        .contains("x-custom-header")
        .doesNotContain("X-Custom-Header");
    assertThat(payload.headers().get("x-custom-header")).isEqualTo("custom value");
    assertThat(new String(payload.rawBody(), StandardCharsets.UTF_8))
        .isEqualTo("{\"key\":\"value\"}");
  }

  @Test
  void shouldSerializeDocumentInWebhookResponseAsReference() throws Exception {
    var document = mock(Document.class);
    when(document.reference())
        .thenReturn(
            new CamundaDocumentReferenceModel(
                "store-id",
                "document-id",
                "content-hash",
                new CamundaDocumentMetadataModel(
                    "text/plain", null, 3L, "file.txt", null, null, null)));
    var executable = mock(WebhookConnectorExecutable.class);
    var webhookResult = mock(WebhookResult.class);
    when(webhookResult.request()).thenReturn(new MappedHttpRequest(Map.of(), Map.of(), Map.of()));
    Function<WebhookResultContext, WebhookHttpResponse> response =
        ctx -> WebhookHttpResponse.ok(Map.of("document", document));
    when(webhookResult.response()).thenReturn(response);
    when(executable.triggerWebhook(any(WebhookProcessingPayload.class))).thenReturn(webhookResult);
    registerWebhook("documentPath", executable);

    var request =
        HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + port + "/inbound/documentPath"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{}"))
            .build();
    var httpResponse =
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

    // Spring MVC must use the connectors document serializer. This works only with Jackson 2.
    assertThat(httpResponse.statusCode()).isEqualTo(200);
    var json = mapper.readTree(httpResponse.body()).get("document");
    assertThat(json.get("camunda.document.type").asText()).isEqualTo("camunda");
    assertThat(json.get("storeId").asText()).isEqualTo("store-id");
    assertThat(json.get("documentId").asText()).isEqualTo("document-id");
    assertThat(json.get("contentHash").asText()).isEqualTo("content-hash");
    assertThat(json.get("metadata").get("fileName").asText()).isEqualTo("file.txt");
    assertThat(json.get("metadata").get("contentType").asText()).isEqualTo("text/plain");
  }

  private void registerWebhook(String path, WebhookConnectorExecutable executable) {
    var details = webhookDefinition("processA", 1, path);
    var context =
        new InboundConnectorContextImpl(
            secretProvider,
            new DefaultValidationProvider(),
            details,
            correlationHandler,
            e -> {},
            mapper,
            new ActivityLogRegistry());
    webhookConnectorRegistry.register(
        new RegisteredExecutable.Activated(
            executable, context, ExecutableId.fromDeduplicationId(details.deduplicationId())));
  }
}
