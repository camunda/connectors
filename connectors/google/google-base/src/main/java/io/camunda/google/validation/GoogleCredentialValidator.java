/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.validation;

import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpRequest;
import com.google.api.client.http.HttpResponse;
import com.google.api.client.http.HttpResponseException;
import com.google.api.services.drive.DriveScopes;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.UserCredentials;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.ErrorCode;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.google.model.Authentication;
import io.camunda.google.model.AuthenticationType;
import io.camunda.google.model.GoogleCredentialConfiguration;
import io.camunda.google.supplier.util.GoogleHttpProxySupport;
import io.camunda.google.supplier.util.GoogleServiceSupplierUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GoogleCredentialValidator
    implements ConfigurationValidator<GoogleCredentialConfiguration> {

  private static final Logger LOG = LoggerFactory.getLogger(GoogleCredentialValidator.class);

  private static final String TOKENINFO_URL = "https://oauth2.googleapis.com/tokeninfo";

  static final String UNAUTHORIZED_MESSAGE = "Google rejected the credential (unauthorized).";
  static final String GENERIC_MESSAGE = "The Google credential could not be validated.";
  static final String MISSING_AUTH_MESSAGE = "Authentication is required.";
  static final String INVALID_SERVICE_ACCOUNT_KEY_MESSAGE =
      "The service account key is not a valid Google service account JSON key.";

  @FunctionalInterface
  interface TokenCheck {
    void run(Authentication authentication) throws Exception;
  }

  private final TokenCheck tokenCheck;

  public GoogleCredentialValidator() {
    this(GoogleCredentialValidator::acquireToken);
  }

  GoogleCredentialValidator(TokenCheck tokenCheck) {
    this.tokenCheck = tokenCheck;
  }

  @Override
  public ConfigurationValidationResult validate(GoogleCredentialConfiguration configuration) {
    Authentication authentication = configuration.authentication();
    if (authentication == null || authentication.authType() == null) {
      return ConfigurationValidationResult.failure(ErrorCode.INVALID_INPUT, MISSING_AUTH_MESSAGE);
    }
    switch (authentication.authType()) {
      case BEARER, REFRESH, SERVICE_ACCOUNT -> {}
      default -> {
        return ConfigurationValidationResult.unsupported();
      }
    }
    try {
      tokenCheck.run(authentication);
      return ConfigurationValidationResult.success();
    } catch (Exception e) {
      if (authentication.authType() == AuthenticationType.SERVICE_ACCOUNT
          && e instanceof IllegalArgumentException) {
        // the key could not be parsed or names another token endpoint, which the user can fix
        LOG.debug("The service account key was not accepted ({})", e.getClass().getName());
        return ConfigurationValidationResult.failure(
            ErrorCode.INVALID_INPUT, INVALID_SERVICE_ACCOUNT_KEY_MESSAGE);
      }
      if (isRejectedByGoogle(e)) {
        LOG.debug("Google rejected the credential ({})", e.getClass().getName());
        return ConfigurationValidationResult.failure(ErrorCode.UNAUTHORIZED, UNAUTHORIZED_MESSAGE);
      }
      LOG.debug("Google credential validation failed ({})", e.getClass().getName());
      return ConfigurationValidationResult.failure(ErrorCode.ERROR, GENERIC_MESSAGE);
    }
  }

  private static boolean isRejectedByGoogle(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof HttpResponseException http && isRejectionStatus(http.getStatusCode())) {
        return true;
      }
    }
    return false;
  }

  private static boolean isRejectionStatus(int statusCode) {
    return statusCode == 400 || statusCode == 401 || statusCode == 403;
  }

  private static void acquireToken(Authentication authentication) throws Exception {
    switch (authentication.authType()) {
      case BEARER -> introspectBearerToken(authentication.bearerToken());
      case REFRESH -> refreshAccessToken(authentication);
      case SERVICE_ACCOUNT -> refreshServiceAccountToken(authentication);
      default -> {}
    }
  }

  private static void refreshAccessToken(Authentication authentication) throws Exception {
    UserCredentials credentials =
        UserCredentials.newBuilder()
            .setHttpTransportFactory(
                GoogleHttpProxySupport.transportFactory(GoogleHttpProxySupport.environment()))
            .setClientId(authentication.oauthClientId())
            .setClientSecret(authentication.oauthClientSecret())
            .setRefreshToken(authentication.oauthRefreshToken())
            .build();
    credentials.refresh();
  }

  private static void refreshServiceAccountToken(Authentication authentication) throws Exception {
    GoogleCredentials credentials =
        ((GoogleCredentials) GoogleServiceSupplierUtil.getCredentials(authentication))
            .createScoped(DriveScopes.DRIVE);
    credentials.refresh();
  }

  private static void introspectBearerToken(String bearerToken) throws Exception {
    GenericUrl url = new GenericUrl(TOKENINFO_URL);
    url.put("access_token", bearerToken);
    HttpRequest request =
        GoogleHttpProxySupport.jvmTrustTransport(GoogleHttpProxySupport.environment())
            .createRequestFactory()
            .buildGetRequest(url);
    request.setLoggingEnabled(false);
    request.setCurlLoggingEnabled(false);
    HttpResponse response = request.execute();
    response.disconnect();
  }
}
