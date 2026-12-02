/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.configuration.A2aClientCommonConfigurationProperties.TransportConfiguration.GrpcConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.Authentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDataPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDocumentPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aSendMessageResult;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus.TaskState;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aAgentCardFetcherImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientConfig;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactoryImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientListener;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSendMessageResponseHandlerImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthHeadersSupplierFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aDocumentToPartConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aPartConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.convert.A2aSdkObjectConverterImpl;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.a2a.client.outbound.A2aMessageSenderImpl;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aCommonSendMessageConfiguration.A2aResponseRetrievalMode;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aSendMessageOperationParameters;
import io.camunda.connector.agenticai.a2a.client.outbound.model.A2aStandaloneOperationConfiguration.SendMessageOperationConfiguration;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Conformance matrix against a running A2A 1.0 agent. It calls an agent that follows the {@code
 * tck-*} behavior prefixes of the A2A conformance suite (ACTS, from a2aproject/a2a-itk), over each
 * transport that the agent card declares.
 *
 * <p>The test does nothing unless the system property {@code a2a.agent.url} is set, for example
 * {@code -Da2a.agent.url=http://127.0.0.1:51080}. Set {@code a2a.agent.authUrl} for a second agent
 * that requires {@code Authorization: Bearer itk-valid-token}. The results go to {@code
 * target/a2a-conformance-<name>.json}, where {@code a2a.agent.name} names the agent.
 */
@EnabledIfSystemProperty(named = "a2a.agent.url", matches = ".+")
class A2aExternalAgentTest {

  private static final List<String> BINDINGS = List.of("JSONRPC", "HTTP+JSON", "GRPC");
  // The ITK agent of a2a-python enforces credentials in an HTTP middleware only, so it does not
  // check them on gRPC. A2aGrpcAuthMetadataTest covers the gRPC metadata.
  private static final List<String> SECURED_BINDINGS = List.of("JSONRPC", "HTTP+JSON");
  private static final String VALID_TOKEN = "itk-valid-token";

  private static final Map<String, String> RESULTS = new LinkedHashMap<>();

  private final String agentUrl = System.getProperty("a2a.agent.url");
  private final String authAgentUrl = System.getProperty("a2a.agent.authUrl");

  private final A2aHttpClientFactory httpClientFactory = httpClientFactory();
  private final A2aAuthHeadersSupplierFactory authFactory =
      new A2aAuthHeadersSupplierFactory(mock(OAuthClientCredentialsTokenResolver.class));
  private final A2aAgentCardFetcherImpl fetcher =
      new A2aAgentCardFetcherImpl(httpClientFactory, authFactory);
  private final A2aSdkClientFactoryImpl clientFactory = clientFactory();
  private final A2aMessageSenderImpl sender = new A2aMessageSenderImpl(clientFactory);

  @TestFactory
  Stream<DynamicTest> openAgentBehaviorsOnEveryTransport() {
    final var cases = new ArrayList<DynamicTest>();
    for (String binding : BINDINGS) {
      cases.add(
          caseOf(
              binding,
              "tck-complete-task",
              agentUrl,
              new NoAuthentication(),
              result -> {
                final var task = assertTask(result);
                assertThat(task.status().state()).isEqualTo(TaskState.COMPLETED);
              }));
      cases.add(
          caseOf(
              binding,
              "tck-message-response",
              agentUrl,
              new NoAuthentication(),
              result -> assertThat(result).isInstanceOf(A2aMessage.class)));
      cases.add(
          caseOf(
              binding,
              "tck-task-failure",
              agentUrl,
              new NoAuthentication(),
              result ->
                  assertThat(assertTask(result).status().state()).isEqualTo(TaskState.FAILED)));
      cases.add(
          caseOf(
              binding,
              "tck-auth-required",
              agentUrl,
              new NoAuthentication(),
              result -> {
                final var task = assertTask(result);
                assertThat(task.status().state()).isEqualTo(TaskState.AUTH_REQUIRED);
              }));
      cases.add(
          caseOf(
              binding,
              "tck-multi-turn",
              agentUrl,
              new NoAuthentication(),
              result ->
                  assertThat(assertTask(result).status().state())
                      .isEqualTo(TaskState.INPUT_REQUIRED)));
      cases.add(
          caseOf(
              binding,
              "tck-artifact-text",
              agentUrl,
              new NoAuthentication(),
              result -> assertArtifactPart(result, A2aTextPart.class)));
      cases.add(
          caseOf(
              binding,
              "tck-artifact-data",
              agentUrl,
              new NoAuthentication(),
              result -> assertArtifactPart(result, A2aDataPart.class)));
      cases.add(
          caseOf(
              binding,
              "tck-artifact-file",
              agentUrl,
              new NoAuthentication(),
              result -> assertArtifactPart(result, A2aDocumentPart.class)));
      // blocking is the default, so the result of a long-running task arrives in one step
      cases.add(
          caseOf(
              binding,
              "tck-long-running",
              agentUrl,
              new NoAuthentication(),
              result ->
                  assertThat(assertTask(result).status().state()).isEqualTo(TaskState.COMPLETED)));
      cases.add(
          DynamicTest.dynamicTest(
              "tck-long-running with polling [" + binding + "]",
              () ->
                  record(binding, "tck-long-running-polling", () -> pollUntilCompleted(binding))));
    }
    return cases.stream();
  }

  private void pollUntilCompleted(String binding) {
    final var raw = fetcher.fetchAgentCardRaw(connection(agentUrl, new NoAuthentication()));
    final var card = onlyBinding(raw, binding);
    final var params =
        A2aSendMessageOperationParameters.builder().text("tck-long-running hello").build();
    final var settings =
        new A2aCommonSendMessageConfiguration(
            new A2aResponseRetrievalMode.Asynchronous(null, null, null, null),
            3,
            Duration.ofSeconds(30));
    final var first =
        sender.sendMessage(card, new SendMessageOperationConfiguration(params, settings));
    final var task = assertTask(first);
    if (task.status().state() == TaskState.COMPLETED) {
      return;
    }
    assertThat(task.status().state().isSubmittedOrWorking()).isTrue();
    try (var client =
        clientFactory.buildClient(
            card, A2aSdkClientListener.NOOP, new A2aSdkClientConfig(3, false, null))) {
      final var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
      while (System.nanoTime() < deadline) {
        final var current = client.getTask(task.id(), 3);
        if (current.status().state() == TaskState.COMPLETED) {
          return;
        }
        try {
          Thread.sleep(500);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
      }
    }
    throw new AssertionError("The task " + task.id() + " did not complete in 20 seconds.");
  }

  @TestFactory
  Stream<DynamicTest> securedAgentWithBearerToken() {
    if (authAgentUrl == null || authAgentUrl.isBlank()) {
      return Stream.empty();
    }
    final var cases = new ArrayList<DynamicTest>();
    for (String binding : SECURED_BINDINGS) {
      cases.add(
          caseOf(
              binding,
              "tck-complete-task",
              authAgentUrl,
              new BearerAuthentication(VALID_TOKEN),
              result ->
                  assertThat(assertTask(result).status().state()).isEqualTo(TaskState.COMPLETED)));
    }
    return cases.stream();
  }

  @TestFactory
  Stream<DynamicTest> securedAgentRejectsMissingOrWrongCredentials() {
    if (authAgentUrl == null || authAgentUrl.isBlank()) {
      return Stream.empty();
    }
    final var cases = new ArrayList<DynamicTest>();
    for (String binding : SECURED_BINDINGS) {
      cases.add(rejection(binding, "secured-no-credentials", new NoAuthentication(), "401"));
      cases.add(
          rejection(binding, "secured-wrong-token", new BearerAuthentication("wrong"), "401"));
    }
    return cases.stream();
  }

  private DynamicTest rejection(
      String binding, String behavior, Authentication authentication, String expectedStatus) {
    return DynamicTest.dynamicTest(
        behavior + " fails with a clear error [" + binding + "]",
        () ->
            record(
                binding,
                behavior,
                () -> {
                  final var thrown =
                      catchThrowable(
                          () -> send(binding, "tck-complete-task", authAgentUrl, authentication));
                  assertThat(thrown).as("the secured agent must reject the call").isNotNull();
                  RESULTS.put(behavior + " " + binding + " message", String.valueOf(thrown));
                  assertThat(String.valueOf(thrown))
                      .contains(expectedStatus)
                      .contains("bearerAuth");
                }));
  }

  /** Shows what a real 1.0 agent pushes, so the webhook parses the real payloads. */
  @TestFactory
  Stream<DynamicTest> pushNotificationsOfTheAgent() {
    return BINDINGS.stream()
        .filter(b -> !b.equals("GRPC"))
        .map(binding ->
            DynamicTest.dynamicTest(
                "push notifications [" + binding + "]",
                () -> record(binding, "push-notification", () -> capturePushes(binding))));
  }

  private void capturePushes(String binding) {
    final var received = new java.util.concurrent.CopyOnWriteArrayList<String>();
    final var bodies = new java.util.concurrent.CopyOnWriteArrayList<String>();
    final com.sun.net.httpserver.HttpServer listener;
    try {
      listener =
          com.sun.net.httpserver.HttpServer.create(
              new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
    listener.createContext(
        "/push",
        exchange -> {
          try (exchange) {
            final var body =
                new String(
                    exchange.getRequestBody().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            bodies.add(body);
            received.add("headers=" + exchange.getRequestHeaders().entrySet() + "\nbody=" + body);
            exchange.sendResponseHeaders(200, -1);
          }
        });
    listener.start();
    try {
      final var raw = fetcher.fetchAgentCardRaw(connection(agentUrl, new NoAuthentication()));
      final var card = onlyBinding(raw, binding);
      final var params =
          A2aSendMessageOperationParameters.builder().text("tck-long-running hello").build();
      final var settings =
          new A2aCommonSendMessageConfiguration(
              new A2aResponseRetrievalMode.Asynchronous(
                  "http://127.0.0.1:" + listener.getAddress().getPort() + "/push",
                  "push-token-1",
                  List.of("Bearer"),
                  "push-credentials-1"),
              3,
              Duration.ofSeconds(30));
      sender.sendMessage(card, new SendMessageOperationConfiguration(params, settings));
      final var deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
      while (!bodies.stream().anyMatch(b -> b.contains("TASK_STATE_COMPLETED"))
          && System.nanoTime() < deadline) {
        try {
          Thread.sleep(250);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
      }
      RESULTS.put("push " + binding + " count", String.valueOf(received.size()));
      for (int i = 0; i < received.size(); i++) {
        RESULTS.put("push " + binding + " #" + i, received.get(i).replace("\n", " | "));
      }
      assertThat(received).isNotEmpty();
      // the webhook parser accepts every payload that the real agent pushes
      final var parser =
          new io.camunda.connector.agenticai.a2a.client.common.sdk.A2aTaskNotificationParserImpl(
              new A2aSdkObjectConverterImpl(
                  new A2aPartConverterImpl(
                      new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE))));
      final var parsed =
          bodies.stream()
              .map(b -> parser.parse(b.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
              .toList();
      assertThat(parsed).isNotEmpty();
      assertThat(bodies).anyMatch(b -> b.contains("TASK_STATE_COMPLETED"));
    } finally {
      listener.stop(0);
    }
  }

  @Test
  void theCardOfTheSecuredAgentStaysPublic() {
    if (authAgentUrl == null || authAgentUrl.isBlank()) {
      return;
    }
    final var card = fetcher.fetchAgentCardRaw(connection(authAgentUrl, new NoAuthentication()));
    assertThat(card.sdkAgentCard().securitySchemes()).isNotEmpty();
  }

  @AfterAll
  static void writeReport() throws Exception {
    final var name = System.getProperty("a2a.agent.name", "agent");
    final var dir = Path.of("target");
    Files.createDirectories(dir);
    final var lines = new ArrayList<String>();
    RESULTS.forEach((k, v) -> lines.add("  \"" + k + "\": \"" + v.replace("\"", "'") + "\""));
    Files.writeString(
        dir.resolve("a2a-conformance-" + name + ".json"),
        "{\n" + String.join(",\n", lines) + "\n}\n");
  }

  private DynamicTest caseOf(
      String binding,
      String behavior,
      String url,
      Authentication authentication,
      java.util.function.Consumer<A2aSendMessageResult> assertion) {
    return DynamicTest.dynamicTest(
        behavior + " [" + binding + "]",
        () ->
            record(
                binding,
                behavior,
                () -> assertion.accept(send(binding, behavior + " hello", url, authentication))));
  }

  private static void record(String binding, String behavior, Runnable check) {
    final var key = behavior + " " + binding;
    try {
      check.run();
      RESULTS.put(key, "pass");
    } catch (Throwable t) {
      RESULTS.put(key, "fail: " + String.valueOf(t.getMessage()).split("\n")[0]);
      throw t;
    }
  }

  private A2aSendMessageResult send(
      String binding, String text, String url, Authentication authentication) {
    final var raw = fetcher.fetchAgentCardRaw(connection(url, authentication));
    final var card = onlyBinding(raw, binding);
    final var params = A2aSendMessageOperationParameters.builder().text(text).build();
    final var settings =
        new A2aCommonSendMessageConfiguration(
            new A2aResponseRetrievalMode.Synchronous(), 3, Duration.ofSeconds(30));
    return sender.sendMessage(card, new SendMessageOperationConfiguration(params, settings));
  }

  private static A2aSdkAgentCard onlyBinding(A2aSdkAgentCard card, String binding) {
    final var interfaces =
        card.sdkAgentCard().supportedInterfaces().stream()
            .filter(i -> binding.equals(i.protocolBinding()))
            .filter(i -> AgentInterface.CURRENT_PROTOCOL_VERSION.equals(i.protocolVersion()))
            .toList();
    assertThat(interfaces).as("agent card interface for " + binding).isNotEmpty();
    return new A2aSdkAgentCard(
        AgentCard.builder(card.sdkAgentCard()).supportedInterfaces(interfaces).build(),
        card.authentication());
  }

  private static A2aConnectionConfiguration connection(String url, Authentication authentication) {
    return new A2aConnectionConfiguration(url, null, null, null, authentication);
  }

  private static A2aTask assertTask(A2aSendMessageResult result) {
    assertThat(result).isInstanceOf(A2aTask.class);
    return (A2aTask) result;
  }

  private static void assertArtifactPart(A2aSendMessageResult result, Class<?> partType) {
    final var task = assertTask(result);
    assertThat(task.status().state()).isEqualTo(TaskState.COMPLETED);
    assertThat(task.artifacts()).isNotEmpty();
    assertThat(task.artifacts().stream().flatMap(a -> a.contents().stream()))
        .anyMatch(partType::isInstance);
  }

  private static A2aHttpClientFactory httpClientFactory() {
    final var factory = mock(A2aHttpClientFactory.class);
    when(factory.createHttpClient()).thenReturn(new JdkA2AHttpClient());
    return factory;
  }

  private A2aSdkClientFactoryImpl clientFactory() {
    final var partConverter =
        new A2aPartConverterImpl(new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE));
    final var objectConverter = new A2aSdkObjectConverterImpl(partConverter);
    return new A2aSdkClientFactoryImpl(
        new TransportConfiguration(new GrpcConfiguration(false)),
        httpClientFactory,
        new A2aSendMessageResponseHandlerImpl(objectConverter),
        new A2aDocumentToPartConverterImpl(new ObjectMapper()),
        objectConverter,
        authFactory);
  }
}
