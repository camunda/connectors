/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.gdrive.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.api.services.drive.Drive;
import com.google.api.services.drive.DriveScopes;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.ServiceAccountCredentials;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.gdrive.BaseTest;
import io.camunda.connector.gdrive.model.request.GoogleDriveRequest;
import io.camunda.connector.validation.impl.DefaultValidationProvider;
import io.camunda.google.model.Authentication;
import io.camunda.google.model.AuthenticationType;
import io.camunda.google.supplier.GoogleDriveServiceSupplier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith(SystemStubsExtension.class)
class GoogleApplicationDefaultCredentialsTest extends BaseTest {

  private static final String SAAS_ENV_VAR = "CAMUNDA_CONNECTOR_RUNTIME_SAAS";
  private static final String RESOURCE = "\"resource\":{\"type\":\"folder\",\"name\":\"f\"}";
  private static final String ADC = "{\"authType\":\"adc\"}";
  private static final String SERVICE_ACCOUNT_EMAIL =
      "adc-test@example-project.iam.gserviceaccount.com";

  @SystemStub private EnvironmentVariables environment;

  private GoogleDriveRequest bind(String json) {
    OutboundConnectorContext context =
        getContextBuilderWithSecrets()
            .validation(new DefaultValidationProvider())
            .variables(json)
            .build();
    return context.bindVariables(GoogleDriveRequest.class);
  }

  @Test
  void inline_outsideSaaS_bindsWithoutAnyFields() {
    environment.set(SAAS_ENV_VAR, null);

    GoogleDriveRequest request = bind("{\"authentication\":" + ADC + "," + RESOURCE + "}");

    assertThat(request.getAuthentication().authType()).isEqualTo(AuthenticationType.ADC);
  }

  @Test
  void savedCredential_outsideSaaS_binds() {
    environment.set(SAAS_ENV_VAR, null);

    GoogleDriveRequest request =
        bind("{\"googleCredential\":{\"authentication\":" + ADC + "}," + RESOURCE + "}");

    assertThat(request.getAuthentication().authType()).isEqualTo(AuthenticationType.ADC);
  }

  @Test
  void inline_inSaaS_failsValidation() {
    environment.set(SAAS_ENV_VAR, "true");
    String json = "{\"authentication\":" + ADC + "," + RESOURCE + "}";

    assertThatThrownBy(() -> bind(json))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Application default credentials are not available in SaaS");
  }

  @Test
  void savedCredential_inSaaS_failsValidation() {
    environment.set(SAAS_ENV_VAR, "true");
    String json = "{\"googleCredential\":{\"authentication\":" + ADC + "}," + RESOURCE + "}";

    assertThatThrownBy(() -> bind(json))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Application default credentials are not available in SaaS");
  }

  @Test
  void otherAuthenticationTypes_inSaaS_areNotAffected() {
    environment.set(SAAS_ENV_VAR, "true");
    String json =
        "{\"authentication\":{\"authType\":\"service_account\",\"serviceAccountKey\":\"the-key\"},"
            + RESOURCE
            + "}";

    GoogleDriveRequest request = bind(json);

    assertThat(request.getAuthentication().authType())
        .isEqualTo(AuthenticationType.SERVICE_ACCOUNT);
  }

  @Test
  void driveClient_usesTheCredentialsOfTheEnvironment(@TempDir Path dir) throws Exception {
    environment.set(SAAS_ENV_VAR, null);
    Path keyFile = dir.resolve("application-default-credentials.json");
    Files.writeString(keyFile, serviceAccountKey());
    environment.set("GOOGLE_APPLICATION_CREDENTIALS", keyFile.toString());

    Drive drive =
        GoogleDriveServiceSupplier.createDriveClientInstance(
            new Authentication(AuthenticationType.ADC, null, null, null, null, null));

    // The client wraps the initializer it is given and keeps the original in this private field.
    // Reading it through AssertJ also keeps the test from compiling against the credentials
    // artifact.
    assertThat(drive)
        .extracting("httpRequestInitializer")
        .isInstanceOf(HttpCredentialsAdapter.class)
        .extracting("credentials")
        .isInstanceOfSatisfying(
            ServiceAccountCredentials.class,
            credentials -> {
              assertThat(credentials.getClientEmail()).isEqualTo(SERVICE_ACCOUNT_EMAIL);
              assertThat(credentials.getScopes()).containsExactly(DriveScopes.DRIVE);
            });
  }

  /** A syntactically valid key with a throwaway RSA key pair. It is never sent to Google. */
  private static String serviceAccountKey() throws GeneralSecurityException {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    var pem =
        Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
            .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
    return "{\"type\":\"service_account\",\"private_key_id\":\"key-id\","
        + "\"client_id\":\"1234567890\",\"client_email\":\""
        + SERVICE_ACCOUNT_EMAIL
        + "\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\n"
        + pem.replace("\n", "\\n")
        + "\\n-----END PRIVATE KEY-----\\n\"}";
  }
}
