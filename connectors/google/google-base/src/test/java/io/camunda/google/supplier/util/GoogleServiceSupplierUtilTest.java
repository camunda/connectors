/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.supplier.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.api.services.drive.DriveScopes;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import io.camunda.google.model.Authentication;
import io.camunda.google.model.AuthenticationType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;

class GoogleServiceSupplierUtilTest {

  @Test
  void bearerCredentials_doNotAttemptRefresh() throws IOException {
    var auth = new Authentication(AuthenticationType.BEARER, "token", null, null, null, null);

    var credentials = (GoogleCredentials) GoogleServiceSupplierUtil.getCredentials(auth);
    credentials.refreshIfExpired();

    assertThat(credentials.getAccessToken().getTokenValue()).isEqualTo("token");
    assertThat(credentials.getAccessToken().getExpirationTime()).isAfter(new Date());
  }

  @Test
  void bearerAdapter_doesNotAttemptRefresh() throws IOException {
    var auth = new Authentication(AuthenticationType.BEARER, "token", null, null, null, null);

    var adapter = GoogleServiceSupplierUtil.getHttpHttpCredentialsAdapter(auth);

    assertThat(adapter.getCredentials().getRequestMetadata().get("Authorization"))
        .containsExactly("Bearer token");
  }

  @Test
  void serviceAccountCredentials_areParsedFromTheKey() {
    var auth = serviceAccountAuthentication(serviceAccountKey());

    var credentials = GoogleServiceSupplierUtil.getCredentials(auth);

    assertThat(credentials).isInstanceOf(ServiceAccountCredentials.class);
    assertThat(((ServiceAccountCredentials) credentials).getClientEmail())
        .isEqualTo(SERVICE_ACCOUNT_EMAIL);
  }

  @Test
  void serviceAccountAdapter_requestsTheDriveScope() {
    var auth = serviceAccountAuthentication(serviceAccountKey());

    var adapter = GoogleServiceSupplierUtil.getHttpHttpCredentialsAdapter(auth);

    assertThat(((ServiceAccountCredentials) adapter.getCredentials()).getScopes())
        .containsExactly(DriveScopes.DRIVE);
  }

  @Test
  void serviceAccountKey_notJson_failsWithoutLeakingTheKey() {
    var auth = serviceAccountAuthentication("SENSITIVE-KEY");

    assertThatThrownBy(() -> GoogleServiceSupplierUtil.getCredentials(auth))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("SENSITIVE-KEY");
  }

  @Test
  void serviceAccountKey_wrongCredentialType_fails() {
    var auth =
        serviceAccountAuthentication(
            "{\"type\":\"authorized_user\",\"client_id\":\"c\",\"client_secret\":\"s\","
                + "\"refresh_token\":\"SENSITIVE-TOKEN\"}");

    assertThatThrownBy(() -> GoogleServiceSupplierUtil.getCredentials(auth))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("SENSITIVE-TOKEN");
  }

  private static final String SERVICE_ACCOUNT_EMAIL =
      "connector@example-project.iam.gserviceaccount.com";

  private static Authentication serviceAccountAuthentication(String key) {
    return new Authentication(AuthenticationType.SERVICE_ACCOUNT, null, null, null, null, key);
  }

  /** Builds a syntactically valid key with a throwaway RSA key pair. It is never sent to Google. */
  private static String serviceAccountKey() {
    try {
      var generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      var pem =
          Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
              .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
      return "{\"type\":\"service_account\",\"project_id\":\"example-project\","
          + "\"private_key_id\":\"key-id\",\"client_id\":\"1234567890\","
          + "\"client_email\":\""
          + SERVICE_ACCOUNT_EMAIL
          + "\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\n"
          + pem.replace("\n", "\\n")
          + "\\n-----END PRIVATE KEY-----\\n\"}";
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
