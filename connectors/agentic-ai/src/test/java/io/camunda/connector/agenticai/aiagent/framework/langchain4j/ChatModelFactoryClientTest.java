/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.framework.langchain4j;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiModel;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties;
import io.camunda.connector.agenticai.common.FakeProxyServer;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;

class ChatModelFactoryClientTest {

  @Test
  void appliesConfiguredProxyToVertexAiServiceAccountTokenRequest() throws Exception {
    try (var fakeProxy = new FakeProxyServer(null, null, "{}");
        var googleAuthHttpProxySupport =
            new GoogleAuthHttpProxySupport(fakeProxy.toProxyConfiguration())) {
      final var proxyConfiguration = fakeProxy.toProxyConfiguration();
      final var factory =
          new ChatModelFactoryImpl(
              new Binder(List.of())
                  .bindOrCreate(
                      "camunda.connector.agenticai",
                      Bindable.of(AgenticAiConnectorsConfigurationProperties.class)),
              new ChatModelHttpProxySupport(
                  proxyConfiguration, new JdkHttpClientProxyConfigurator(proxyConfiguration)),
              googleAuthHttpProxySupport);
      final var providerConfiguration =
          new GoogleVertexAiProviderConfiguration(
              new GoogleVertexAiConnection(
                  "project-id",
                  "europe-west1",
                  "http://192.0.2.1:1",
                  new ServiceAccountCredentialsAuthentication(
                      serviceAccountKeyJson("http://192.0.2.2:1/token")),
                  null,
                  new GoogleVertexAiModel("gemini-2.5-pro", null)));

      fakeProxy.assertRoutes(
          "POST http://192.0.2.2:1/token",
          () -> {
            try (var chatModel = factory.createChatModel(providerConfiguration)) {
              chatModel.chat("hi");
            }
          });
    }
  }

  private static String serviceAccountKeyJson(String tokenUri) throws Exception {
    final var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    final var privateKeyPem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    return new ObjectMapper()
        .writeValueAsString(
            Map.of(
                "type", "service_account",
                "project_id", "project-id",
                "private_key_id", "key-id",
                "private_key", privateKeyPem,
                "client_email", "sa@project-id.iam.gserviceaccount.com",
                "client_id", "1",
                "token_uri", tokenUri));
  }
}
