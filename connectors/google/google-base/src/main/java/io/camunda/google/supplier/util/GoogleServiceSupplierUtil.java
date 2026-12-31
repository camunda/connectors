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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Set;

public final class GoogleServiceSupplierUtil {

  // The current endpoint, and the one that older key files name. Both are Google's.
  private static final Set<URI> GOOGLE_TOKEN_SERVER_URIS =
      Set.of(
          URI.create("https://oauth2.googleapis.com/token"),
          URI.create("https://accounts.google.com/o/oauth2/token"));

  private GoogleServiceSupplierUtil() {}

  public static HttpCredentialsAdapter getHttpHttpCredentialsAdapter(final Authentication auth) {
    Credentials creds = getCredentials(auth);
    if (auth.authType() == AuthenticationType.BEARER
        || auth.authType() == AuthenticationType.SERVICE_ACCOUNT
        || auth.authType() == AuthenticationType.ADC) {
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
    if (auth.authType() == AuthenticationType.ADC) {
      return getApplicationDefaultCredentials();
    }
    return UserCredentials.newBuilder()
        .setClientId(auth.oauthClientId())
        .setClientSecret(auth.oauthClientSecret())
        .setRefreshToken(auth.oauthRefreshToken())
        .build();
  }

  private static GoogleCredentials getApplicationDefaultCredentials() {
    try {
      return GoogleCredentials.getApplicationDefault();
    } catch (IOException e) {
      throw new IllegalStateException(
          "No application default credentials were found in the environment of the connector"
              + " runtime",
          e);
    }
  }

  private static ServiceAccountCredentials getServiceAccountCredentials(final String key) {
    final ServiceAccountCredentials credentials;
    try {
      credentials =
          ServiceAccountCredentials.fromStream(
              new ByteArrayInputStream(key.getBytes(StandardCharsets.UTF_8)));
    } catch (IOException | RuntimeException e) {
      // the message of the library exception can quote parts of the key, and a field of the wrong
      // type surfaces as a ClassCastException, so any failure becomes the same message
      throw new IllegalArgumentException(
          "The service account key is not a valid service account JSON key");
    }
    // The key names the endpoint its token request is sent to, and the key is supplied by the
    // user. Anything but a Google endpoint would let a crafted key make the runtime send
    // requests to another host, and the error message would show the response.
    if (!GOOGLE_TOKEN_SERVER_URIS.contains(credentials.getTokenServerUri())) {
      throw new IllegalArgumentException(
          "The service account key must use a Google token endpoint: " + GOOGLE_TOKEN_SERVER_URIS);
    }
    return credentials;
  }

  public static NetHttpTransport getNetHttpTransport() {
    try {
      return GoogleNetHttpTransport.newTrustedTransport();
    } catch (GeneralSecurityException | IOException e) {
      throw new RuntimeException("An error occurred while creating the HTTP_TRANSPORT", e);
    }
  }
}
