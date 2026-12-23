/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingmodel;

import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith(SystemStubsExtension.class)
class GoogleVertexAiEmbeddingProxyTest {

  @SystemStub private EnvironmentVariables environment;

  @Test
  void routesServiceAccountTokenRequestThroughConnectorProxy() throws Exception {
    try (var proxy = new FakeProxyServer(null, null, "{}")) {
      var credentials =
          new DefaultEmbeddingModelFactory(proxy.toProxyConfiguration())
              .createGoogleServiceAccountCredentials(
                  new ServiceAccountCredentialsAuthentication(
                      serviceAccountKeyJson("https://oauth2.example.test/token")));

      proxy.assertRoutes("CONNECT oauth2.example.test:443", credentials::refresh);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"PROXY", "PLAIN_PROXY"})
  void routesEmbeddingRequestThroughConnectorProxy(String variablePrefix) throws Exception {
    // The fake proxy answers the plain HTTP token request itself, so the embedding call follows.
    try (var proxy =
        new FakeProxyServer(
            null,
            null,
            "{\"access_token\":\"token\",\"expires_in\":3600,\"token_type\":\"Bearer\"}")) {
      final var port =
          String.valueOf(
              proxy.toProxyConfiguration().getProxyDetails("https").orElseThrow().port());
      for (var scheme : new String[] {"HTTP", "HTTPS"}) {
        environment.set("CONNECTOR_%s_%s_HOST".formatted(scheme, variablePrefix), "127.0.0.1");
        environment.set("CONNECTOR_%s_%s_PORT".formatted(scheme, variablePrefix), port);
      }
      var model =
          new DefaultEmbeddingModelFactory(EnvironmentProxyConfiguration.withPlainProxySupport())
              .createEmbeddingModel(
                  new GoogleVertexAiEmbeddingModelProvider(
                      new GoogleVertexAiEmbeddingModelProvider.Configuration(
                          "project-id",
                          "us-central1",
                          new ServiceAccountCredentialsAuthentication(
                              serviceAccountKeyJson("http://oauth2.example.test/token")),
                          "text-embedding-005",
                          768,
                          null,
                          0)));

      proxy.assertRoutes(
          "CONNECT us-central1-aiplatform.googleapis.com:443", () -> model.embed("text"));
    }
  }

  private static String serviceAccountKeyJson(String tokenUri) throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    var pem =
        "-----BEGIN PRIVATE KEY-----\\n"
            + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\\n-----END PRIVATE KEY-----\\n";
    return """
    {"type":"service_account","project_id":"p","private_key_id":"k",
     "private_key":"%s","client_email":"sa@p.iam.gserviceaccount.com","client_id":"1",
     "token_uri":"%s"}
    """
        .formatted(pem, tokenUri);
  }
}
