/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript.gcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.IdTokenProvider;
import com.google.auth.oauth2.ImpersonatedCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.auth.oauth2.UserCredentials;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import io.camunda.connector.managedscript.api.ManagedCodeSettings;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GcpManagedCodeAutoConfigurationTest {

  private static final String FUNCTION_SA = "executor@camunda-p.iam.gserviceaccount.com";
  private static final String BUILD_SA = "builder@camunda-p.iam.gserviceaccount.com";
  private static final String DEPLOYER_SA = "deployer@camunda-p.iam.gserviceaccount.com";

  /**
   * A workload identity federation configuration that reads its token from a file: loading it needs
   * neither the network nor the metadata server.
   */
  private static final String WORKLOAD_IDENTITY_FEDERATION =
      """
      {
        "type": "external_account",
        "audience": "//iam.googleapis.com/projects/123/locations/global/workloadIdentityPools/pool/providers/provider",
        "subject_token_type": "urn:ietf:params:oauth:token-type:jwt",
        "token_url": "https://sts.googleapis.com/v1/token",
        "credential_source": {"file": "/var/run/secrets/tokens/gcp-token"}
      }
      """;

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(GcpManagedCodeAutoConfiguration.class));

  private final ApplicationContextRunner configured =
      contextRunner.withPropertyValues("camunda.connector.managed-code.enabled=true");

  private final ApplicationContextRunner gcp =
      configured.withBean(
          GcpClients.ApplicationDefault.class,
          () -> GcpManagedCodeAutoConfigurationTest::serviceAccount);

  @Test
  void createsProvidersOnDemand() {
    contextRunner.run(context -> assertThat(context).doesNotHaveBean(CloudProviderFactory.class));
    gcp.run(context -> {
      assertThat(context).doesNotHaveBean(GcpCloudRunManagedCodeProvider.class);
      var factory = context.getBean("managedScript.gcp", CloudProviderFactory.class);
      var config =
          new CloudProviderFactory.Configuration(
              "gcpDefault",
              null,
              null,
              null,
              "camunda-p",
              null,
              FUNCTION_SA,
              BUILD_SA,
              null,
              null,
              null,
              null,
              null);
      try (var provider =
          (GcpCloudRunManagedCodeProvider)
              factory.create(new ManagedCodeSettings("test-", null), "europe-west1", config)) {
        assertThat(provider.name()).isEqualTo("gcp");
      }
      assertThatThrownBy(() ->
              factory.create(
                  new ManagedCodeSettings("test-", java.time.Duration.ofSeconds(3596)),
                  "europe-west1",
                  config))
          .hasMessageContaining("at most 3595 seconds");
    });
  }

  @Test
  void readsServiceAccountKeyInMemoryWithoutLoadingDefaultCredentials() {
    configured
        .withBean(
            GcpClients.ApplicationDefault.class,
            () ->
                () -> {
                  throw new AssertionError("Unexpected ADC lookup");
                })
        .run(context -> {
          var factory = context.getBean(CloudProviderFactory.class);
          var config = keyConfiguration("\"token_uri\":\"https://oauth2.googleapis.com/token\"");
          try (var provider =
              (GcpCloudRunManagedCodeProvider)
                  factory.create(new ManagedCodeSettings("test-", null), "europe-west1", config)) {
            assertThat(provider.name()).isEqualTo("gcp");
          }
        });
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "https://example.invalid/token|googleapis.com",
        "https://oauth2.googleapis.com/token|example.invalid"
      })
  void rejectsNonstandardKeysBeforeCreatingClients(String tokenUri, String universeDomain) {
    configured.run(context -> {
      var factory = context.getBean(CloudProviderFactory.class);
      var config =
          keyConfiguration(
              "\"token_uri\":\"%s\",\"universe_domain\":\"%s\""
                  .formatted(tokenUri, universeDomain));
      try (var clients = mockStatic(GcpClients.class)) {
        assertThatThrownBy(() ->
                factory.create(new ManagedCodeSettings("test-", null), "europe-west1", config))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Use a standard Google service account key");
        clients.verifyNoInteractions();
      }
    });
  }

  private static CloudProviderFactory.Configuration keyConfiguration(String endpoints) {
    var pem =
        java.util.Base64.getEncoder()
            .encodeToString(
                ((ServiceAccountCredentials) serviceAccount()).getPrivateKey().getEncoded());
    var json =
        """
        {"type":"service_account","client_id":"123","client_email":"%s","private_key_id":"key",
         "private_key":"-----BEGIN PRIVATE KEY-----\\n%s\\n-----END PRIVATE KEY-----\\n",
         %s}
        """
            .formatted(DEPLOYER_SA, pem, endpoints);
    return new CloudProviderFactory.Configuration(
        "gcpKey",
        null,
        null,
        null,
        "camunda-p",
        json,
        FUNCTION_SA,
        BUILD_SA,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void hasDefaultsForTheMemoryAndTheMaxInstanceCount() {
    final var properties =
        new GcpManagedCodeProperties(
            "camunda-p", "europe-west1", FUNCTION_SA, BUILD_SA, null, null, null);
    assertThat(properties.memoryMb()).isEqualTo(512);
    assertThat(properties.availableMemory()).isEqualTo("512Mi");
    assertThat(properties.maxInstanceCount()).isEqualTo(1000);
    assertThat(properties.deployerServiceAccount()).isNull();
    assertThat(properties.location()).isEqualTo("projects/camunda-p/locations/europe-west1");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"project-id", "region", "function-service-account", "build-service-account"})
  void rejectsMissingSettings(String setting) {
    assertThatThrownBy(() ->
            new GcpManagedCodeProperties(
                setting.equals("project-id") ? "" : "camunda-p",
                setting.equals("region") ? "" : "europe-west1",
                setting.equals("function-service-account") ? "" : FUNCTION_SA,
                setting.equals("build-service-account") ? "" : BUILD_SA,
                null,
                null,
                null))
        .hasMessageContaining(setting + " must be set");
  }

  @Test
  void rejectsCredentialsThatCannotMintIdTokens() {
    assertThatThrownBy(() -> GcpClients.deployer(workloadIdentityFederation(), null))
        .hasMessageContaining("deployer-service-account");
  }

  @Test
  void impersonatesTheDeployerOverAWorkloadIdentityFederationFile() throws IOException {
    final var credentials = GcpClients.deployer(workloadIdentityFederation(), DEPLOYER_SA);

    assertThat(credentials)
        .isInstanceOfSatisfying(
            ImpersonatedCredentials.class,
            impersonated -> assertThat(impersonated.getAccount()).isEqualTo(DEPLOYER_SA))
        .isInstanceOf(IdTokenProvider.class);
  }

  @Test
  void refusesAUserLoginWithoutADeployer() {
    final var login =
        UserCredentials.newBuilder()
            .setClientId("client")
            .setClientSecret("secret")
            .setRefreshToken("refresh")
            .build();

    assertThatThrownBy(() -> GcpClients.deployer(login, null))
        .hasMessageContaining("deployer-service-account");
    assertThat(GcpClients.deployer(login, DEPLOYER_SA)).isInstanceOf(ImpersonatedCredentials.class);
  }

  @Test
  void usesTheApplicationDefaultCredentialsAsTheyAreWithoutADeployer() throws IOException {
    assertThat(GcpClients.deployer(serviceAccount(), null))
        .isInstanceOf(ServiceAccountCredentials.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 0, 127, 32769})
  void rejectsAMemoryOutsideTheRange(int memoryMb) {
    assertThatThrownBy(() ->
            new GcpManagedCodeProperties("p", "r", FUNCTION_SA, BUILD_SA, null, memoryMb, null))
        .hasMessageContaining("memory-mb " + memoryMb + " must be between 128 and 32768");
  }

  @Test
  void rejectsANonPositiveMaxInstanceCount() {
    assertThatThrownBy(
            () -> new GcpManagedCodeProperties("p", "r", FUNCTION_SA, BUILD_SA, null, null, 0))
        .hasMessageContaining("max-instance-count 0 must be positive");
  }

  @Test
  void rejectsAFunctionServiceAccountThatIsNotAnEmail() {
    assertThatThrownBy(
            () -> new GcpManagedCodeProperties("p", "r", "executor", BUILD_SA, null, null, null))
        .hasMessageContaining("must be the email of a service account");
  }

  @Test
  void rejectsADeployerServiceAccountThatIsNotAnEmail() {
    assertThatThrownBy(() ->
            new GcpManagedCodeProperties("p", "r", FUNCTION_SA, BUILD_SA, "deployer", null, null))
        .hasMessageContaining("gcp.deployer-service-account 'deployer' must be the email");
  }

  @Test
  void readsTheMemoryThatTheApiReportsInBytes() {
    assertThat(GcpManagedCodeProperties.memoryBytes("512Mi")).isEqualTo(512L * 1024 * 1024);
    assertThat(GcpManagedCodeProperties.memoryBytes("536870912")).isEqualTo(512L * 1024 * 1024);
    assertThat(GcpManagedCodeProperties.memoryBytes("1Gi")).isEqualTo(1024L * 1024 * 1024);
    assertThat(GcpManagedCodeProperties.memoryBytes("512M")).isEqualTo(512_000_000L);
    assertThat(GcpManagedCodeProperties.memoryBytes("")).isEqualTo(-1);
    assertThat(GcpManagedCodeProperties.memoryBytes("0.5Gi")).isEqualTo(-1);
  }

  private static GoogleCredentials serviceAccount() {
    try {
      final var generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return ServiceAccountCredentials.newBuilder()
          .setClientEmail("runtime@camunda-p.iam.gserviceaccount.com")
          .setPrivateKey(generator.generateKeyPair().getPrivate())
          .setPrivateKeyId("key")
          .setProjectId("camunda-p")
          .build();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static GoogleCredentials workloadIdentityFederation() throws IOException {
    return GoogleCredentials.fromStream(
        new ByteArrayInputStream(WORKLOAD_IDENTITY_FEDERATION.getBytes(StandardCharsets.UTF_8)));
  }
}
