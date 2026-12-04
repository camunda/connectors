/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.google.gcs.model.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BlobId;
import io.camunda.connector.google.gcs.model.request.Authentication;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ObjectStorageExecutorProxyTest {

  private final RecordingProxy proxy = RecordingProxy.start();

  @AfterEach
  void stopProxy() {
    proxy.close();
  }

  private ObjectStorageExecutor executorWithKey(String jsonKey) {
    var authentication = new Authentication();
    authentication.setJsonKey(jsonKey);
    ProxyConfiguration viaTestProxy =
        protocol -> Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null));
    return new ObjectStorageExecutor(authentication, request -> null, viaTestProxy);
  }

  @Test
  void storageRequestsGoThroughProxy() throws Exception {
    var executor = executorWithKey("{}");

    // never resolvable: only the proxy can have received the request
    try (var storage =
        executor
            .storageOptions()
            .setHost("http://storage.invalid")
            .setProjectId("project")
            .setCredentials(NoCredentials.getInstance())
            .build()
            .getService()) {
      catchThrowable(() -> storage.get(BlobId.of("bucket", "file")));
    }

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("GET http://storage.invalid/"));
  }

  @Test
  void serviceAccountTokenRequestGoesThroughProxy() throws Exception {
    var executor = executorWithKey(serviceAccountKey("http://token.invalid/token"));

    catchThrowable(() -> executor.getSAC().refresh());

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("POST http://token.invalid/token"));
  }

  private static String serviceAccountKey(String tokenUri) throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    String pem =
        "-----BEGIN PRIVATE KEY-----\\n"
            + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\\n-----END PRIVATE KEY-----\\n";
    return """
    {
      "type": "service_account",
      "project_id": "project",
      "private_key_id": "key",
      "private_key": "%s",
      "client_email": "test@project.iam.gserviceaccount.com",
      "client_id": "1",
      "token_uri": "%s"
    }
    """
        .formatted(pem, tokenUri);
  }
}
