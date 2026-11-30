/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.supplier.util;

import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.services.drive.DriveScopes;
import com.google.auth.Credentials;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.UserCredentials;
import io.camunda.google.model.Authentication;
import io.camunda.google.model.AuthenticationType;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

public final class GoogleServiceSupplierUtil {

  private GoogleServiceSupplierUtil() {}

  public static HttpCredentialsAdapter getHttpHttpCredentialsAdapter(final Authentication auth) {
    Credentials creds = getCredentials(auth);
    if (auth.authType() == AuthenticationType.BEARER) {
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
    return UserCredentials.newBuilder()
        .setHttpTransportFactory(
            GoogleHttpProxySupport.transportFactory(GoogleHttpProxySupport.environment()))
        .setClientId(auth.oauthClientId())
        .setClientSecret(auth.oauthClientSecret())
        .setRefreshToken(auth.oauthRefreshToken())
        .build();
  }

  public static NetHttpTransport getNetHttpTransport() {
    return GoogleHttpProxySupport.apiTransport(GoogleHttpProxySupport.environment());
  }
}
