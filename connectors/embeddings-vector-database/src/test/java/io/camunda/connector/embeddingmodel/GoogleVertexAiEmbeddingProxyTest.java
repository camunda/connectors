/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingmodel;

import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class GoogleVertexAiEmbeddingProxyTest {

  @Test
  void routesServiceAccountTokenRequestThroughConnectorProxy() throws Exception {
    try (var proxy = new FakeProxyServer(null, null, "{}")) {
      var credentials =
          new DefaultEmbeddingModelFactory(proxy.toProxyConfiguration())
              .createGoogleServiceAccountCredentials(
                  new ServiceAccountCredentialsAuthentication(serviceAccountKeyJson()));

      proxy.assertRoutes("CONNECT oauth2.example.test:443", credentials::refresh);
    }
  }

  private static String serviceAccountKeyJson() throws Exception {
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
     "token_uri":"https://oauth2.example.test/token"}
    """
        .formatted(pem);
  }
}
