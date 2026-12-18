/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.Resource;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.JobContext;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import io.camunda.connector.managedscript.api.ErrorCode;
import io.camunda.connector.managedscript.api.ExecutionResponse;
import io.camunda.connector.managedscript.api.ScriptLanguage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CloudEnvironmentsTest {
  private final ManagedCodeProperties properties =
      new ManagedCodeProperties(true, null, null, null, null, null, null, null, null);
  private final JobContext job = mock(JobContext.class);
  private final CamundaClient client = mock(CamundaClient.class, RETURNS_DEEP_STUBS);

  @ParameterizedTest
  @ValueSource(strings = {"awsDefault", "gcpDefault"})
  void saasRejectsImplicitIdentityEvenForManuallyBoundTasks(String authentication) {
    var config =
        new ExecutionConfiguration(
            authentication,
            "us-east-1",
            "test-",
            null,
            null,
            "role",
            "project",
            null,
            "function",
            "build",
            null,
            null,
            null,
            null,
            null);
    try (var environments = new CloudEnvironments(Map.of(), properties, true)) {
      for (var request :
          List.of(
              new ManagedScriptRequest(config, null, null, null),
              new ManagedScriptRequest(null, config, null, null))) {
        assertThatThrownBy(() -> environments.handle(client, "cluster", job, request))
            .isInstanceOf(ConnectorException.class)
            .hasMessageContaining("not available on Camunda SaaS");
      }
    }
    assertThat(config.provider(false)).isEqualTo(authentication.substring(0, 3));
  }

  @Test
  void keepsProvisioningAfterJobTimeoutWhileOtherClientsAreEvicted() throws Exception {
    stubScript();
    var started = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var slow =
        new FakeProvider() {
          @Override
          public void ensureExecutors(ScriptLanguage language) {
            started.countDown();
            try {
              release.await();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          }
        };
    var created = new ArrayList<FakeProvider>();
    CloudProviderFactory factory =
        (settings, region, config) -> {
          var provider = created.isEmpty() ? slow : new FakeProvider();
          created.add(provider);
          return provider;
        };
    var shortWait =
        new ManagedCodeProperties(
            true, null, null, null, Duration.ofMillis(100), null, null, null, null);
    var request =
        ConnectorsObjectMapperSupplier.getCopy()
            .readValue(
                """
                {"inline":{"authentication":"awsDefault","region":"us-east-1","deploymentNamePrefix":"test-","executionRoleArn":"role"}}
                """,
                ManagedScriptRequest.class);
    try (var environments =
        new CloudEnvironments(Map.of("managedScript.aws", factory), shortWait, false)) {
      var outcome = environments.handle(client, "first", job, request);
      assertThat(outcome)
          .isInstanceOfSatisfying(
              ManagedScriptJobHandler.Outcome.Failed.class,
              failed -> assertThat(failed.code()).isEqualTo("PROVISIONING_PENDING"));
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
      for (int i = 0; i < 32; i++) {
        environments.handle(client, "other-" + i, job, request);
      }
      release.countDown();
      assertThat(environments.handle(client, "first", job, request))
          .isInstanceOf(ManagedScriptJobHandler.Outcome.Completed.class);
      assertThat(slow.calls).hasSize(1);
    } finally {
      release.countDown();
    }
  }

  private void stubScript() throws Exception {
    var metadata = mock(Resource.class);
    when(metadata.getResourceName()).thenReturn("sum.py");
    when(metadata.getTenantId()).thenReturn("tenant");
    when(client.newResourceGetRequest(7L).send().get(anyLong(), any(TimeUnit.class)))
        .thenReturn(metadata);
    when(client.newResourceContentBinaryGetRequest(7L).send().get(anyLong(), any(TimeUnit.class)))
        .thenReturn("print(1)");
    when(job.getTenantId()).thenReturn("tenant");
    when(job.getCustomHeaders())
        .thenReturn(
            Map.of(
                "linkedResources",
                "[{\"resourceKey\":\"7\",\"resourceType\":\"ManagedScript\",\"linkName\":\"script\"}]"));
  }

  @Test
  void consumesARetryForPersistentInvocationThrottlingAcrossEviction() throws Exception {
    stubScript();
    when(job.getRetries()).thenReturn(3);
    var clock = new AtomicLong();
    var throttled = ExecutionResponse.failed(ErrorCode.PLATFORM_THROTTLED, "busy");
    CloudProviderFactory factory =
        (settings, region, config) -> new FakeProvider().respond(throttled);
    var request =
        ConnectorsObjectMapperSupplier.getCopy()
            .readValue(
                """
                {"inline":{"authentication":"awsDefault","region":"us-east-1","deploymentNamePrefix":"test-","executionRoleArn":"role"}}
                """,
                ManagedScriptRequest.class);
    try (var environments =
        new CloudEnvironments(
            Map.of("managedScript.aws", factory), properties, false, clock::get)) {
      for (int i = 0; i < 33; i++) {
        var result =
            (ManagedScriptJobHandler.Outcome.Failed)
                environments.handle(client, "cluster-" + i, job, request);
        assertThat(result.retries()).isEqualTo(3);
      }
      clock.addAndGet(properties.provisioningTimeout().multipliedBy(2).toNanos() + 1);
      var retry =
          (ManagedScriptJobHandler.Outcome.Failed)
              environments.handle(client, "cluster-0", job, request);
      assertThat(retry.code()).isEqualTo("PLATFORM_THROTTLED");
      assertThat(retry.retries()).isNull();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"awsDefault", "gcpDefault"})
  void equivalentSettingsReuseTheSameExecutor(String authentication) throws Exception {
    stubScript();
    var prefixes = new ArrayList<String>();
    CloudProviderFactory factory =
        (settings, region, config) -> {
          prefixes.add(settings.deploymentNamePrefix());
          return new FakeProvider();
        };
    var mapper = ConnectorsObjectMapperSupplier.getCopy();
    var settings =
        mapper
            .createObjectNode()
            .put("authentication", authentication)
            .put("deploymentNamePrefix", "test-")
            .put("region", "us-east-1");
    if ("awsDefault".equals(authentication)) {
      settings.put("executionRoleArn", "role");
    } else {
      settings
          .put("projectId", "project")
          .put("functionServiceAccount", "function")
          .put("buildServiceAccount", "build");
    }
    try (var environments =
        new CloudEnvironments(
            Map.of("managedScript.aws", factory, "managedScript.gcp", factory),
            properties,
            false)) {
      var input = mapper.createObjectNode();
      input.set("inline", settings);
      environments.handle(
          client, "cluster", job, mapper.treeToValue(input, ManagedScriptRequest.class));
      settings
          .put("memoryMb", 512)
          .put("executionRoleArn", "role")
          .put("projectId", "project")
          .put("logRetentionDays", 30)
          .put("maxInstanceCount", 1000);
      environments.handle(
          client, "cluster", job, mapper.treeToValue(input, ManagedScriptRequest.class));
      assertThat(prefixes).hasSize(1);
      settings.put("memoryMb", 1024);
      environments.handle(
          client, "cluster", job, mapper.treeToValue(input, ManagedScriptRequest.class));
      assertThat(prefixes).hasSize(2).doesNotHaveDuplicates();
    }
  }

  @Test
  void reusesOnlyMatchingClientsAndPassesOnlyScriptInput() throws Exception {
    stubScript();
    var prefixes = new ArrayList<String>();
    var regions = new ArrayList<String>();
    var providers = new ArrayList<FakeProvider>();
    CloudProviderFactory factory =
        (settings, region, config) -> {
          prefixes.add(settings.deploymentNamePrefix());
          regions.add(region);
          var provider = new FakeProvider();
          providers.add(provider);
          return provider;
        };
    var request =
        ConnectorsObjectMapperSupplier.getCopy()
            .readValue(
                """
                {"configuration":{"authentication":"awsKeys","region":"us-east-1","deploymentNamePrefix":"test-",
                 "accessKeyId":"example","secretAccessKey":"first","executionRoleArn":"role"},
                 "inline":{"authentication":"gcpDefault"},"regionOverride":"eu-west-1","scriptInput":{"amount":42}}
                """,
                ManagedScriptRequest.class);
    try (var environments =
        new CloudEnvironments(Map.of("managedScript.aws", factory), properties, true)) {
      for (int i = 0; i < 2; i++) {
        assertThat(environments.handle(client, "cluster", job, request))
            .isInstanceOf(ManagedScriptJobHandler.Outcome.Completed.class);
      }
      assertThat(providers).hasSize(1);
      assertThat(providers.getFirst().ensureCalls()).isOne();
      assertThat(providers.getFirst().calls)
          .hasSize(2)
          .allSatisfy(call -> assertThat(call.request().variables()).containsOnlyKeys("amount"));
      var rotated =
          new ExecutionConfiguration(
              "awsKeys",
              "eu-west-1",
              "test-",
              "example",
              "second",
              "role",
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      environments.handle(
          client, "cluster", job, new ManagedScriptRequest(null, rotated, null, null));
      environments.handle(client, "other", job, request);
      environments.handle(
          client,
          "cluster",
          job,
          new ManagedScriptRequest(request.configuration(), null, " ", null));
      assertThat(regions).containsExactly("eu-west-1", "eu-west-1", "eu-west-1", "us-east-1");
      assertThat(prefixes.get(0))
          .isEqualTo(prefixes.get(1))
          .isNotEqualTo(prefixes.get(2))
          .isNotEqualTo(prefixes.get(3));
    }
  }

  @Test
  void closesEvictedClientsAndRemainingClientsOnShutdown() {
    class CloseableProvider extends FakeProvider implements AutoCloseable {
      @Override
      public void close() {}
    }
    var clients = new ArrayList<CloseableProvider>();
    CloudProviderFactory factory =
        (settings, region, config) -> {
          var provider = mock(CloseableProvider.class);
          clients.add(provider);
          return provider;
        };
    var config =
        new ExecutionConfiguration(
            "awsKeys",
            "us-east-1",
            "test-",
            "example",
            "test",
            "role",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    try (var environments =
        new CloudEnvironments(Map.of("managedScript.aws", factory), properties, true)) {
      for (int i = 0; i < 33; i++) {
        environments.handle(
            client, "cluster-" + i, job, new ManagedScriptRequest(config, null, null, null));
      }
      verify(clients.getFirst()).close();
    }
    clients.forEach(provider -> verify(provider).close());
  }

  @Test
  void doesNotFallBackToRuntimeCredentialsOrExposeProviderErrors() {
    CloudProviderFactory factory =
        (settings, region, config) -> {
          throw new IllegalArgumentException("sensitive");
        };
    try (var environments =
        new CloudEnvironments(Map.of("managedScript.aws", factory), properties, false)) {
      assertThatThrownBy(() ->
              environments.handle(
                  client, "cluster", job, new ManagedScriptRequest(null, null, null, null)))
          .hasMessageContaining("inline settings");
      var config =
          new ExecutionConfiguration(
              "awsDefault",
              "us-east-1",
              "test-",
              null,
              null,
              "role",
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      assertThatThrownBy(() ->
              environments.handle(
                  client, "cluster", job, new ManagedScriptRequest(null, config, null, null)))
          .isInstanceOf(ConnectorException.class)
          .hasMessageNotContaining("sensitive")
          .hasNoCause();
    }
  }
}
