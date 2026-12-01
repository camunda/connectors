/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.supplier.util;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.services.drive.DriveScopes;
import com.google.auth.Credentials;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.auth.oauth2.UserCredentials;
import io.camunda.google.model.Authentication;
import io.camunda.google.model.AuthenticationType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

public final class GoogleServiceSupplierUtil {

  private GoogleServiceSupplierUtil() {}

  public static HttpCredentialsAdapter getHttpHttpCredentialsAdapter(final Authentication auth) {
    Credentials creds = getCredentials(auth);
    if (auth.authType() == AuthenticationType.BEARER
        || auth.authType() == AuthenticationType.SERVICE_ACCOUNT) {
      creds = ((GoogleCredentials) creds).createScoped(DriveScopes.DRIVE);
    }

    return new HttpCredentialsAdapter(creds);
  }

  public static Credentials getCredentials(Authentication auth) {
    if (auth.authType() == AuthenticationType.BEARER) {
      AccessToken accessToken =
          new AccessToken(auth.bearerToken(), Date.from(Instant.now().plus(1, ChronoUnit.HOURS)));
      GoogleCredentials googleCredentials = new GoogleCredentials(accessToken);
      return googleCredentials;
    }
    if (auth.authType() == AuthenticationType.SERVICE_ACCOUNT) {
      return getServiceAccountCredentials(auth.serviceAccountKey());
    }
    return UserCredentials.newBuilder()
        .setClientId(auth.oauthClientId())
        .setClientSecret(auth.oauthClientSecret())
        .setRefreshToken(auth.oauthRefreshToken())
        .build();
  }

  private static ServiceAccountCredentials getServiceAccountCredentials(final String key) {
    try {
      return ServiceAccountCredentials.fromStream(
          new ByteArrayInputStream(key.getBytes(StandardCharsets.UTF_8)));
    } catch (IOException | IllegalArgumentException e) {
      // the message of the library exception can quote parts of the key, so it is not propagated
      throw new IllegalArgumentException(
          "The service account key is not a valid service account JSON key");
    }
  }

  public static NetHttpTransport getNetHttpTransport() {
    try {
      return GoogleNetHttpTransport.newTrustedTransport();
    } catch (GeneralSecurityException | IOException e) {
      throw new RuntimeException("An error occurred while creating the HTTP_TRANSPORT", e);
    }
  }
}
