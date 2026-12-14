/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.framework.langchain4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import dev.langchain4j.model.azure.AzureOpenAiChatModel;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureClientCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureOpenAiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;

class AzureOpenAiTokenProxyRoutingTest {

  @Test
  void routesClientCredentialsTokenRequestThroughConfiguredProxy() throws Exception {
    try (var proxy = new RecordingProxy();
        var googleAuthHttpProxySupport = new GoogleAuthHttpProxySupport(ProxyConfiguration.NONE)) {
      final var proxyConfiguration = proxy.toProxyConfiguration();
      final var factory =
          new ChatModelFactoryImpl(
              defaultConfigurationProperties(),
              new ChatModelHttpProxySupport(
                  proxyConfiguration, new JdkHttpClientProxyConfigurator(proxyConfiguration)),
              googleAuthHttpProxySupport);

      final var tokenCredential = createTokenCredential(factory, "https://192.0.2.1:1");

      final var tokenRequest =
          new Thread(() -> {
            try {
              tokenCredential.getTokenSync(
                  new TokenRequestContext().addScopes("https://example.com/.default"));
            } catch (RuntimeException ignored) {
              // the proxy does not open tunnels, so the request fails after it was recorded
            }
          });
      tokenRequest.setDaemon(true);
      tokenRequest.start();

      assertThat(proxy.awaitRequestLineStartingWith("CONNECT ", Duration.ofSeconds(5)))
          .as("token request routed through proxy, recorded: %s", proxy.requestLines)
          .isTrue();
    }
  }

  private static TokenCredential createTokenCredential(
      ChatModelFactoryImpl factory, String authorityHost) {
    final var configuration =
        new AzureOpenAiProviderConfiguration(
            new AzureOpenAiConnection(
                "https://azure-openai-endpoint.local",
                new AzureClientCredentialsAuthentication(
                    "client-id", "client-secret", "tenant-id", authorityHost),
                new TimeoutConfiguration(Duration.ofSeconds(5)),
                new AzureOpenAiProviderConfiguration.AzureOpenAiModel("gpt-4o", null)));

    final var chatModelBuilder = spy(AzureOpenAiChatModel.builder());
    try (var chatModel = mockStatic(AzureOpenAiChatModel.class, Answers.CALLS_REAL_METHODS)) {
      chatModel.when(AzureOpenAiChatModel::builder).thenReturn(chatModelBuilder);
      factory.createChatModel(configuration);
    }

    final var captor = ArgumentCaptor.forClass(TokenCredential.class);
    verify(chatModelBuilder).tokenCredential(captor.capture());
    return captor.getValue();
  }

  private static AgenticAiConnectorsConfigurationProperties defaultConfigurationProperties() {
    return new Binder(List.of())
        .bindOrCreate(
            "camunda.connector.agenticai",
            Bindable.of(AgenticAiConnectorsConfigurationProperties.class));
  }

  /** Records the first line of each connection and closes it. Opens no tunnels. */
  private static final class RecordingProxy implements AutoCloseable {
    private final ServerSocket serverSocket;
    private final List<String> requestLines = new CopyOnWriteArrayList<>();

    RecordingProxy() throws IOException {
      serverSocket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress());
      final var acceptThread = new Thread(this::acceptLoop);
      acceptThread.setDaemon(true);
      acceptThread.start();
    }

    ProxyConfiguration toProxyConfiguration() {
      return scheme ->
          Optional.of(
              new ProxyConfiguration.ProxyDetails(
                  scheme,
                  serverSocket.getInetAddress().getHostAddress(),
                  serverSocket.getLocalPort(),
                  null,
                  null));
    }

    boolean awaitRequestLineStartingWith(String prefix, Duration timeout)
        throws InterruptedException {
      final long deadline = System.nanoTime() + timeout.toNanos();
      while (requestLines.stream().noneMatch(line -> line.startsWith(prefix))) {
        if (System.nanoTime() >= deadline) {
          return false;
        }
        TimeUnit.MILLISECONDS.sleep(10);
      }
      return true;
    }

    private void acceptLoop() {
      while (!serverSocket.isClosed()) {
        try (Socket socket = serverSocket.accept()) {
          requestLines.add(readLine(socket));
          socket
              .getOutputStream()
              .write("HTTP/1.1 502 Bad Gateway\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        } catch (IOException e) {
          // closed by the test or reset by the client
        }
      }
    }

    private static String readLine(Socket socket) throws IOException {
      final var in = socket.getInputStream();
      final var line = new StringBuilder();
      int c;
      while ((c = in.read()) != -1 && c != '\n') {
        if (c != '\r') {
          line.append((char) c);
        }
      }
      return line.toString();
    }

    @Override
    public void close() throws IOException {
      serverSocket.close();
    }
  }
}
