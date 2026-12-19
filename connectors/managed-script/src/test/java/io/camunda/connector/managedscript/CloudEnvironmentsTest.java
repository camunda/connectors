/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.managedscript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.Resource;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.api.outbound.JobContext;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.managedscript.ManagedScriptJobHandler.Outcome;
import io.camunda.connector.managedscript.api.CloudProviderFactory;
import io.camunda.connector.managedscript.api.ErrorCode;
import io.camunda.connector.managedscript.api.ExecutionResponse;
import io.camunda.connector.managedscript.api.ProvisioningException;
import io.camunda.connector.managedscript.api.ScriptLanguage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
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
              new ManagedScriptRequest(config, null, null),
              new ManagedScriptRequest(null, config, null))) {
        assertThatThrownBy(() -> environments.handle(client, "cluster", job, request))
            .isInstanceOf(ConnectorException.class)
            .hasMessageContaining("not available on Camunda SaaS");
      }
    }
    assertThat(config.provider(false)).isEqualTo(authentication.substring(0, 3));
  }

  @Test
  void releasesTheOnlyWorkerWhileProvisioningAndKeepsTheAttemptAcrossEviction() throws Exception {
    stubScript();
    when(job.getRetries()).thenReturn(3);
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
    var request = awsRequest();
    try (var environments =
            new CloudEnvironments(Map.of("managedScript.aws", factory), properties, false);
        var worker = Executors.newSingleThreadExecutor()) {
      try {
        var pending = worker.submit(() -> environments.handle(client, "first", job, request));
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(
                worker
                    .submit(() -> afterProvisioning(environments, "healthy", request))
                    .get(5, TimeUnit.SECONDS))
            .isInstanceOf(Outcome.Completed.class);
        assertThat(pending.get())
            .isInstanceOfSatisfying(
                Outcome.Failed.class,
                failed -> {
                  assertThat(failed.code()).isEqualTo("PROVISIONING_PENDING");
                  assertThat(failed.retries()).isEqualTo(3);
                  assertThat(failed.backoff()).isEqualTo(properties.provisioningRetryBackoff());
                });
        for (int i = 0; i < 32; i++) {
          assertThat(afterProvisioning(environments, "other-" + i, request))
              .isInstanceOf(Outcome.Completed.class);
        }
      } finally {
        release.countDown();
      }
      assertThat(afterProvisioning(environments, "first", request))
          .isInstanceOf(Outcome.Completed.class);
      assertThat(slow.calls).hasSize(1);
    }
  }

  @Test
  void reportsPermanentFailureEvenWhenTheNextJobArrivesAfterBackoff() throws Exception {
    stubScript();
    var clock = new AtomicLong();
    var provider =
        new FakeProvider()
            .failEnsure(new ProvisioningException(ErrorCode.PLATFORM_REJECTED, "invalid settings"));
    CloudProviderFactory factory = (settings, region, config) -> provider;
    var request = awsRequest();
    try (var environments =
        new CloudEnvironments(
            Map.of("managedScript.aws", factory), properties, false, clock::get)) {
      var failure =
          await()
              .pollInSameThread()
              .pollInterval(Duration.ofMillis(5))
              .until(
                  () -> {
                    clock.addAndGet(properties.provisioningRetryBackoff().toNanos());
                    return environments.handle(client, "cluster", job, request);
                  },
                  CloudEnvironmentsTest::notPending);
      assertThat(failure)
          .isInstanceOfSatisfying(
              Outcome.Failed.class,
              failed -> {
                assertThat(failed.code()).isEqualTo("PLATFORM_REJECTED");
                assertThat(failed.retries()).isZero();
              });
      assertThat(provider.calls).isEmpty();
      clock.addAndGet(properties.provisioningRetryBackoff().toNanos());
      assertThat(afterProvisioning(environments, "cluster", request))
          .isInstanceOf(Outcome.Completed.class);
    }
  }

  @Test
  void givesReadyEnvironmentsAnInvocationBeforeEvictionInRoundRobinOrder() throws Exception {
    stubScript();
    when(job.getRetries()).thenReturn(3);
    var clock = new AtomicLong();
    var providers = new ArrayList<FakeProvider>();
    CloudProviderFactory factory =
        (settings, region, config) -> {
          var provider = new FakeProvider();
          providers.add(provider);
          return provider;
        };
    var request = awsRequest();
    try (var environments =
        new CloudEnvironments(
            Map.of("managedScript.aws", factory), properties, false, clock::get)) {
      for (int i = 0; i < 32; i++) {
        assertThat(notPending(environments.handle(client, "cluster-" + i, job, request))).isFalse();
      }
      await().until(() -> providers.stream().allMatch(provider -> provider.ensureCalls() == 1));
      clock.addAndGet(properties.provisioningRetryBackoff().toNanos());
      assertThatThrownBy(() -> environments.handle(client, "cluster-32", job, request))
          .isInstanceOfSatisfying(
              ConnectorRetryException.class,
              retry -> {
                assertThat(retry.getErrorCode()).isEqualTo("CONCURRENCY_LIMITED");
                assertThat(retry.getRetries()).isEqualTo(3);
                assertThat(retry.getBackoffDuration())
                    .isEqualTo(properties.provisioningRetryBackoff());
              });
      for (int i = 0; i < 33; i++) {
        assertThat(afterProvisioning(environments, "cluster-" + i, request))
            .isInstanceOf(Outcome.Completed.class);
      }
      assertThat(providers)
          .hasSize(33)
          .allSatisfy(provider -> assertThat(provider.calls).hasSize(1));
    }
  }

  @Test
  void reportsAnUnseenPermanentFailureAfterCloudClientEviction() throws Exception {
    stubScript();
    var clock = new AtomicLong();
    var failedProvider =
        new FakeProvider()
            .failEnsure(new ProvisioningException(ErrorCode.PLATFORM_REJECTED, "provider detail"));
    var providers = new ArrayList<FakeProvider>();
    CloudProviderFactory factory =
        (settings, region, config) -> {
          var provider = providers.isEmpty() ? failedProvider : new FakeProvider();
          providers.add(provider);
          return provider;
        };
    var request = awsRequest();
    try (var environments =
        new CloudEnvironments(
            Map.of("managedScript.aws", factory), properties, false, clock::get)) {
      assertThat(notPending(environments.handle(client, "first", job, request))).isFalse();
      await().until(() -> failedProvider.ensureCalls() == 1);
      for (int i = 0; i < 32; i++) {
        afterProvisioning(environments, "other-" + i, request);
      }
      clock.addAndGet(properties.provisioningRetryBackoff().toNanos());
      var failure = environments.handle(client, "first", job, request);
      assertThat(providers).hasSize(34);
      assertThat(failure)
          .isInstanceOfSatisfying(
              Outcome.Failed.class,
              failed -> {
                assertThat(failed.code()).isEqualTo("PLATFORM_REJECTED");
                assertThat(failed.retries()).isZero();
                assertThat(failed.message()).doesNotContain("provider detail");
              });
      assertThat(afterProvisioning(environments, "first", request))
          .isInstanceOf(Outcome.Completed.class);
    }
  }

  @Test
  void retriesMissingDeploymentOnceWithoutConsumingARetry() throws Exception {
    stubScript();
    var missing = ExecutionResponse.failed(ErrorCode.DEPLOYMENT_MISSING, "missing");
    var provider = new FakeProvider().respond(missing, missing);
    CloudProviderFactory factory = (settings, region, config) -> provider;
    var request = awsRequest();
    try (var environments =
        new CloudEnvironments(Map.of("managedScript.aws", factory), properties, false)) {
      assertThat(afterProvisioning(environments, "cluster", request))
          .isInstanceOfSatisfying(
              Outcome.Failed.class,
              failed -> {
                assertThat(failed.code()).isEqualTo("DEPLOYMENT_MISSING");
                assertThat(failed.retries()).isNull();
              });
      assertThat(provider.calls).hasSize(2);
      assertThat(afterProvisioning(environments, "cluster", request))
          .isInstanceOf(Outcome.Completed.class);
    }
  }

  private static ManagedScriptRequest awsRequest() throws Exception {
    return ConnectorsObjectMapperSupplier.getCopy()
        .readValue(
            """
            {"inline":{"authentication":"awsDefault","region":"us-east-1","deploymentNamePrefix":"test-","executionRoleArn":"role"}}
            """,
            ManagedScriptRequest.class);
  }

  private Outcome afterProvisioning(
      CloudEnvironments environments, String cluster, ManagedScriptRequest request) {
    return await()
        .pollInSameThread()
        .pollDelay(Duration.ZERO)
        .pollInterval(Duration.ofMillis(5))
        .until(
            () -> environments.handle(client, cluster, job, request),
            CloudEnvironmentsTest::notPending);
  }

  private static boolean notPending(Outcome outcome) {
    return !(outcome instanceof Outcome.Failed failure
        && failure.code().equals("PROVISIONING_PENDING"));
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
    var request = awsRequest();
    try (var environments =
        new CloudEnvironments(
            Map.of("managedScript.aws", factory), properties, false, clock::get)) {
      for (int i = 0; i < 33; i++) {
        var result =
            (ManagedScriptJobHandler.Outcome.Failed)
                afterProvisioning(environments, "cluster-" + i, request);
        assertThat(result.retries()).isEqualTo(3);
      }
      clock.addAndGet(properties.provisioningTimeout().multipliedBy(2).toNanos() + 1);
      var retry =
          (ManagedScriptJobHandler.Outcome.Failed)
              afterProvisioning(environments, "cluster-0", request);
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
    var mapper = ConnectorsObjectMapperSupplier.getCopy();
    var input = mapper.createObjectNode().put("regionOverride", "eu-west-1");
    var settings =
        input
            .putObject("configuration")
            .put("authentication", "awsKeys")
            .put("region", "us-east-1")
            .put("deploymentNamePrefix", "test-")
            .put("accessKeyId", "example")
            .put("secretAccessKey", "first")
            .put("executionRoleArn", "role");
    input.putObject("inline").put("authentication", "gcpDefault").put("region", "eu-west-1");
    input.putObject("scriptInput").put("amount", 42);
    var request = mapper.treeToValue(input, ManagedScriptRequest.class);
    try (var environments =
        new CloudEnvironments(Map.of("managedScript.aws", factory), properties, true)) {
      assertThat(afterProvisioning(environments, "cluster", request))
          .isInstanceOf(Outcome.Completed.class);
      assertThat(environments.handle(client, "cluster", job, request))
          .isInstanceOf(Outcome.Completed.class);
      assertThat(providers).hasSize(1);
      assertThat(providers.getFirst().ensureCalls()).isOne();
      assertThat(providers.getFirst().calls)
          .hasSize(2)
          .allSatisfy(call -> assertThat(call.request().variables()).containsOnlyKeys("amount"));
      var rotated =
          mapper.treeToValue(
              settings.deepCopy().put("secretAccessKey", "second"), ExecutionConfiguration.class);
      environments.handle(client, "cluster", job, new ManagedScriptRequest(null, rotated, null));
      environments.handle(client, "other", job, request);
      settings.put("region", "eu-west-1");
      environments.handle(
          client, "cluster", job, mapper.treeToValue(input, ManagedScriptRequest.class));
      assertThat(regions).containsExactly("us-east-1", "us-east-1", "us-east-1", "eu-west-1");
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
            client, "cluster-" + i, job, new ManagedScriptRequest(config, null, null));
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
                  client, "cluster", job, new ManagedScriptRequest(null, null, null)))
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
                  client, "cluster", job, new ManagedScriptRequest(null, config, null)))
          .isInstanceOf(ConnectorException.class)
          .hasMessageNotContaining("sensitive")
          .hasNoCause();
    }
  }
}
