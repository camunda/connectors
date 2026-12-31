/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.http.base.client.apache.proxy;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static uk.org.webcompere.systemstubs.SystemStubs.restoreSystemProperties;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.http.base.HttpService;
import io.camunda.connector.http.base.authentication.OAuthConstants;
import io.camunda.connector.http.base.client.apache.CustomApacheHttpClient;
import io.camunda.connector.http.base.cloudfunction.CloudFunctionService;
import io.camunda.connector.http.base.model.HttpCommonRequest;
import io.camunda.connector.http.base.model.HttpCommonResult;
import io.camunda.connector.http.base.model.HttpMethod;
import io.camunda.connector.http.base.model.auth.OAuthAuthentication;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import uk.org.webcompere.systemstubs.ThrowingRunnable;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;

/**
 * Checks where requests go once the CONNECTOR_HTTP(S)_PROXY_* variables are set, using a small
 * forward proxy that records each request line and answers every plain HTTP request with a JSON
 * body. Targets on non-resolvable hosts can only succeed through the proxy.
 */
@WireMockTest
class ProxyRoutingTest {

  private static final String METADATA_TOKEN_PATH =
      "/computeMetadata/v1/instance/service-accounts/default/token";

  private RecordingProxy proxy;

  @BeforeEach
  void startProxy() throws IOException {
    clearJvmProxyProperties();
    proxy = RecordingProxy.start();
  }

  @AfterEach
  void stopProxy() throws IOException {
    proxy.close();
    clearJvmProxyProperties();
  }

  private static void clearJvmProxyProperties() {
    for (String scheme : List.of("http", "https")) {
      System.clearProperty(scheme + ".proxyHost");
      System.clearProperty(scheme + ".proxyPort");
    }
    System.clearProperty("http.nonProxyHosts");
  }

  private static HttpCommonRequest getRequest(String url) {
    HttpCommonRequest request = new HttpCommonRequest();
    request.setMethod(HttpMethod.GET);
    request.setUrl(url);
    request.setHeaders(Map.of("Metadata-Flavor", "Google"));
    return request;
  }

  private void withProxyEnv(ThrowingRunnable test) throws Exception {
    withProxyEnv(test, Map.of());
  }

  private void withProxyEnv(ThrowingRunnable test, Map<String, String> extra) throws Exception {
    EnvironmentVariables env =
        new EnvironmentVariables()
            .set("CONNECTOR_HTTP_PROXY_HOST", "localhost")
            .set("CONNECTOR_HTTP_PROXY_PORT", String.valueOf(proxy.port()))
            .set("CONNECTOR_HTTPS_PROXY_HOST", "localhost")
            .set("CONNECTOR_HTTPS_PROXY_PORT", String.valueOf(proxy.port()));
    extra.forEach(env::set);
    restoreSystemProperties(() -> env.execute(test));
  }

  @ParameterizedTest
  @ValueSource(strings = {"metadata.google.internal", "169.254.169.254"})
  void metadataServerRequestGoesToProxy_whenNotInNonProxyHosts(String metadataHost)
      throws Exception {
    withProxyEnv(
        () -> {
          HttpCommonResult result =
              new CustomApacheHttpClient()
                  .execute(getRequest("http://" + metadataHost + METADATA_TOKEN_PATH));

          assertThat(result.status()).isEqualTo(200);
          assertThat(proxy.requestLines())
              .containsExactly("GET http://" + metadataHost + METADATA_TOKEN_PATH + " HTTP/1.1");
        },
        Map.of("CONNECTOR_HTTP_NON_PROXY_HOSTS", "localhost|*.camunda.io"));
  }

  @Test
  void metadataServerRequestGoesToProxy_throughHttpService() throws Exception {
    withProxyEnv(() -> {
      HttpCommonResult result =
          new HttpService()
              .executeConnectorRequest(getRequest("http://metadata.google.internal/x"));

      assertThat(result.status()).isEqualTo(200);
      assertThat(proxy.requestLines())
          .containsExactly("GET http://metadata.google.internal/x HTTP/1.1");
    });
  }

  @Test
  void httpsRequestOpensTunnelThroughProxy() throws Exception {
    withProxyEnv(() -> {
      catchThrowable(
          () -> new CustomApacheHttpClient().execute(getRequest("https://api.example.invalid/x")));

      assertThat(proxy.requestLines()).containsExactly("CONNECT api.example.invalid:443 HTTP/1.1");
    });
  }

  @Test
  void hostInNonProxyHostsGoesDirect(WireMockRuntimeInfo wm) throws Exception {
    stubFor(get("/direct").willReturn(ok("direct")));
    withProxyEnv(
        () -> {
          HttpCommonResult result =
              new CustomApacheHttpClient().execute(getRequest(wm.getHttpBaseUrl() + "/direct"));

          assertThat(result.body()).isEqualTo("direct");
          assertThat(proxy.requestLines()).isEmpty();
          verify(getRequestedFor(urlEqualTo("/direct")));
        },
        Map.of("CONNECTOR_HTTP_NON_PROXY_HOSTS", "localhost"));
  }

  @Test
  void hostInNonProxyHostsGoesDirect_ignoringCase(WireMockRuntimeInfo wm) throws Exception {
    stubFor(get("/direct").willReturn(ok("direct")));
    withProxyEnv(
        () -> {
          HttpCommonResult result =
              new CustomApacheHttpClient()
                  .execute(getRequest("http://LOCALHOST:" + wm.getHttpPort() + "/direct"));

          assertThat(result.body()).isEqualTo("direct");
          assertThat(proxy.requestLines()).isEmpty();
          verify(getRequestedFor(urlEqualTo("/direct")));
        },
        Map.of("CONNECTOR_HTTP_NON_PROXY_HOSTS", "localhost"));
  }

  @Test
  void nothingSet_requestGoesDirect(WireMockRuntimeInfo wm) {
    stubFor(get("/direct").willReturn(ok("direct")));

    HttpCommonResult result =
        new CustomApacheHttpClient().execute(getRequest(wm.getHttpBaseUrl() + "/direct"));

    assertThat(result.body()).isEqualTo("direct");
    assertThat(proxy.requestLines()).isEmpty();
    verify(getRequestedFor(urlEqualTo("/direct")));
  }

  @Test
  void onlyJvmPropertiesSet_jvmProxyIsUsed() throws Exception {
    restoreSystemProperties(() -> {
      System.setProperty("http.proxyHost", "localhost");
      System.setProperty("http.proxyPort", String.valueOf(proxy.port()));
      System.setProperty("http.nonProxyHosts", "");

      HttpCommonResult result =
          new CustomApacheHttpClient().execute(getRequest("http://jvm-proxied.invalid/x"));

      assertThat(result.status()).isEqualTo(200);
      assertThat(proxy.requestLines()).containsExactly("GET http://jvm-proxied.invalid/x HTTP/1.1");
    });
  }

  @Test
  void envProxyIsUsed_evenWhenJvmPropertiesPointElsewhere() throws Exception {
    withProxyEnv(() -> {
      System.setProperty("http.proxyHost", "jvm-proxy.invalid");
      System.setProperty("http.proxyPort", "1");

      HttpCommonResult result =
          new CustomApacheHttpClient().execute(getRequest("http://env-proxied.invalid/x"));

      assertThat(result.status()).isEqualTo(200);
      assertThat(proxy.requestLines()).containsExactly("GET http://env-proxied.invalid/x HTTP/1.1");
    });
  }

  @Test
  void neverWritesJvmProxyProperties() throws Exception {
    withProxyEnv(
        () -> {
          new CustomApacheHttpClient().execute(getRequest("http://env-proxied.invalid/x"));

          for (String property :
              List.of(
                  "http.proxyHost",
                  "http.proxyPort",
                  "https.proxyHost",
                  "https.proxyPort",
                  "http.nonProxyHosts")) {
            assertThat(System.getProperty(property)).as(property).isNull();
          }
        },
        Map.of("CONNECTOR_HTTP_NON_PROXY_HOSTS", "localhost"));
  }

  @Test
  void oauthTokenRequestFollowsTheSameProxyRules() throws Exception {
    withProxyEnv(() -> {
      HttpCommonRequest request = getRequest("http://api.example.invalid/x");
      request.setAuthentication(
          new OAuthAuthentication(
              "http://oauth.example.invalid/token",
              "clientId",
              "secret",
              "audience",
              OAuthConstants.CREDENTIALS_BODY,
              "scopes"));

      HttpCommonResult result = new CustomApacheHttpClient().execute(request);

      assertThat(result.status()).isEqualTo(200);
      assertThat(proxy.requestLines())
          .containsExactly(
              "POST http://oauth.example.invalid/token HTTP/1.1",
              "GET http://api.example.invalid/x HTTP/1.1");
      assertThat(proxy.requests().get(1)).contains("Authorization: Bearer proxied-token");
    });
  }

  @Test
  void cloudFunctionAndEnvProxySet_cloudFunctionCallGoesThroughProxy() throws Exception {
    CloudFunctionService cloudFunctionService = mock(CloudFunctionService.class);
    when(cloudFunctionService.isCloudFunctionEnabled()).thenReturn(true);
    when(cloudFunctionService.toCloudFunctionRequest(any(HttpCommonRequest.class)))
        .thenReturn(getRequest("http://cloud-function.example.invalid/proxy"));
    withProxyEnv(() -> {
      catchThrowable(() ->
          new HttpService(cloudFunctionService)
              .executeConnectorRequest(getRequest("http://target/x")));

      assertThat(proxy.requestLines())
          .containsExactly("GET http://cloud-function.example.invalid/proxy HTTP/1.1");
    });
  }

  /**
   * Minimal forward proxy: records request line and headers, answers plain requests with a JSON
   * body and refuses CONNECT. One request per connection.
   */
  static class RecordingProxy implements AutoCloseable {
    private final ServerSocket serverSocket =
        new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private RecordingProxy() throws IOException {}

    static RecordingProxy start() throws IOException {
      RecordingProxy proxy = new RecordingProxy();
      Thread acceptor = new Thread(proxy::acceptLoop, "recording-proxy");
      acceptor.setDaemon(true);
      acceptor.start();
      return proxy;
    }

    int port() {
      return serverSocket.getLocalPort();
    }

    List<String> requests() {
      return requests;
    }

    List<String> requestLines() {
      return requests.stream().map(r -> r.lines().findFirst().orElse("")).toList();
    }

    private void acceptLoop() {
      while (!serverSocket.isClosed()) {
        try (Socket socket = serverSocket.accept()) {
          handle(socket);
        } catch (IOException ignored) {
          // closed or client went away
        }
      }
    }

    private void handle(Socket socket) throws IOException {
      try (var in =
              new BufferedReader(
                  new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
          OutputStream out = socket.getOutputStream()) {
        handle(in, out);
      }
    }

    private void handle(BufferedReader in, OutputStream out) throws IOException {
      StringBuilder request = new StringBuilder();
      int contentLength = 0;
      String line;
      while ((line = in.readLine()) != null && !line.isEmpty()) {
        request.append(line).append('\n');
        if (line.toLowerCase().startsWith("content-length:")) {
          contentLength = parseContentLength(line.substring(15).trim());
        }
      }
      for (int i = 0; i < contentLength; i++) {
        in.read();
      }
      requests.add(request.toString());
      String response;
      if (request.toString().startsWith("CONNECT ")) {
        response = "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
      } else {
        String body = "{\"" + OAuthConstants.ACCESS_TOKEN + "\":\"proxied-token\"}";
        response =
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                + body.length()
                + "\r\nConnection: close\r\n\r\n"
                + body;
      }
      out.write(response.getBytes(StandardCharsets.UTF_8));
      out.flush();
    }

    private static int parseContentLength(String value) {
      try {
        return Integer.parseInt(value);
      } catch (NumberFormatException e) {
        return 0;
      }
    }

    @Override
    public void close() throws IOException {
      serverSocket.close();
    }
  }
}
