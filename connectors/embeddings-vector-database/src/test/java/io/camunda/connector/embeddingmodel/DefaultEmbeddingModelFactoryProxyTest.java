/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingmodel;

import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import io.camunda.connector.agenticai.testsupport.FakeProxyServer;
import io.camunda.connector.model.embedding.models.AzureOpenAiEmbeddingModelProvider.AzureAuthentication;
import org.junit.jupiter.api.Test;

class DefaultEmbeddingModelFactoryProxyTest {

  @Test
  void routesEntraIdTokenRequestThroughConnectorProxy() throws Exception {
    try (var proxy = new FakeProxyServer(null, null, "")) {
      TokenCredential credential =
          new DefaultEmbeddingModelFactory(proxy.toProxyConfiguration())
              .buildClientSecretCredential(
                  new AzureAuthentication.AzureClientCredentialsAuthentication(
                      "client-id", "client-secret", "tenant-id", null));

      proxy.assertRoutes(
          "CONNECT login.microsoftonline.com:443",
          () ->
              credential.getTokenSync(new TokenRequestContext().addScopes("api://test/.default")));
    }
  }
}
