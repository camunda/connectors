/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.testutil;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;

public final class GoogleServiceAccountKeys {

  private GoogleServiceAccountKeys() {}

  /**
   * Builds a syntactically valid service account key with a throwaway RSA key pair. It is never
   * sent to Google.
   */
  public static String serviceAccountKey(String tokenUri) {
    try {
      final var generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      final var pem =
          Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
              .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
      return ConnectorsObjectMapperSupplier.getCopy()
          .writeValueAsString(
              Map.of(
                  "type", "service_account",
                  "project_id", "test-project",
                  "private_key_id", "key-id",
                  "client_id", "1234567890",
                  "token_uri", tokenUri,
                  "client_email", "connector@test-project.iam.gserviceaccount.com",
                  "private_key",
                      "-----BEGIN PRIVATE KEY-----\n" + pem + "\n-----END PRIVATE KEY-----\n"));
    } catch (GeneralSecurityException | JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
