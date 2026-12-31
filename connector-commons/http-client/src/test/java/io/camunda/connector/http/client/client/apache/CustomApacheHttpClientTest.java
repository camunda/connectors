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
package io.camunda.connector.http.client.client.apache;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static uk.org.webcompere.systemstubs.SystemStubs.restoreSystemProperties;
import static uk.org.webcompere.systemstubs.SystemStubs.withEnvironmentVariables;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.matching.MultipartValuePatternBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.http.client.HttpClientObjectMapperSupplier;
import io.camunda.connector.http.client.authentication.OAuthConstants;
import io.camunda.connector.http.client.authentication.OAuthTokenCacheHolder;
import io.camunda.connector.http.client.mapper.HttpResponse;
import io.camunda.connector.http.client.mapper.ResponseMappers;
import io.camunda.connector.http.client.model.HttpClientRequest;
import io.camunda.connector.http.client.model.HttpMethod;
import io.camunda.connector.http.client.model.auth.ApiKeyAuthentication;
import io.camunda.connector.http.client.model.auth.ApiKeyLocation;
import io.camunda.connector.http.client.model.auth.BasicAuthentication;
import io.camunda.connector.http.client.model.auth.BearerAuthentication;
import io.camunda.connector.http.client.model.auth.OAuthAuthentication;
import io.camunda.connector.http.client.model.auth.OAuthRefreshTokenAuthentication;
import io.camunda.connector.test.utils.DockerImages;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.commons.text.StringEscapeUtils;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import wiremock.com.fasterxml.jackson.databind.node.JsonNodeFactory;
import wiremock.com.fasterxml.jackson.databind.node.POJONode;

@WireMockTest
public class CustomApacheHttpClientTest {
  private static final String SQUID = "squid";

  private final CustomApacheHttpClient httpClient = new CustomApacheHttpClient();
  private final ObjectMapper objectMapper = HttpClientObjectMapperSupplier.getCopy();

  @Nested
  class ProxyTests {

    private static final WireMockServer proxy = new WireMockServer(options().dynamicPort());
    private static CustomApacheHttpClient httpClient;
    private static GenericContainer<?> proxyContainer;

    @BeforeAll
    public static void setUp() {
      proxy.start();
      proxyContainer =
          new GenericContainer<>(DockerImageName.parse(DockerImages.get(SQUID)))
              .withExposedPorts(3128)
              .withClasspathResourceMapping(
                  "squid.conf", "/etc/squid/squid.conf", BindMode.READ_ONLY)
              .withClasspathResourceMapping("passwords", "/etc/squid/passwords", BindMode.READ_ONLY)
              .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forListeningPort());
      Testcontainers.exposeHostPorts(proxy.port());
      proxyContainer.withAccessToHost(true);
      proxyContainer.start();
      httpClient = new CustomApacheHttpClient();
    }

    private static void setAllSystemProperties() {
      String proxyHost = proxyContainer.getHost();
      Integer proxyPort = proxyContainer.getMappedPort(3128);
      System.setProperty("http.proxyHost", proxyHost);
      System.setProperty("http.proxyPort", proxyPort.toString());
      System.setProperty("http.nonProxyHosts", "");
      System.setProperty("https.proxyHost", proxyHost);
      System.setProperty("https.proxyPort", proxyPort.toString());
      System.setProperty("https.nonProxyHosts", "");
      System.setProperty("http.proxyUser", "my-user");
      System.setProperty("http.proxyPassword", "demo");
    }

    private static void unsetAllSystemProperties() {
      System.clearProperty("http.proxyHost");
      System.clearProperty("http.proxyPort");
      System.clearProperty("http.nonProxyHosts");
      System.clearProperty("https.proxyHost");
      System.clearProperty("https.proxyPort");
      System.clearProperty("https.nonProxyHosts");
      System.clearProperty("http.proxyUser");
      System.clearProperty("http.proxyPassword");
    }

    @AfterAll
    public static void tearDown() {
      unsetAllSystemProperties();
      proxy.stop();
      proxyContainer.stop();
    }

    @BeforeEach
    public void resetProxy() {
      unsetAllSystemProperties();
      proxy.resetAll();
    }

    @Test
    public void shouldReturn200_whenAuthenticationRequiredAndProvidedAsSystemProperty(
        WireMockRuntimeInfo wmRuntimeInfo) {
      proxy.stubFor(get("/protected").willReturn(ok().withBody("Hello, world!")));
      setAllSystemProperties();

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/protected"));
      var response = httpClient.execute(request, ResponseMappers.asString());
      assertThat(response).isNotNull();
      assertThat(response.status()).isEqualTo(200);
      assertThat(response.entity()).isEqualTo("Hello, world!");
      assertThat(response.headers().get("Via").getFirst()).contains("squid");
      proxy.verify(getRequestedFor(urlEqualTo("/protected")));
    }

    private static Stream<Arguments> provideValidDataAsEnvVars() {
      return Stream.of(
          Arguments.of("my-user", "demo", "/protected"),
          Arguments.of( // username: user-with?special%char password: pass%?word
              "user-with?special%char", "pass%?word", "/protected"),
          Arguments.of("", "", "/path"));
    }

    @ParameterizedTest
    @MethodSource("provideValidDataAsEnvVars")
    public void shouldReturn200_whenValidEnvVar(
        String user, String password, String path, WireMockRuntimeInfo wmRuntimeInfo)
        throws Exception {
      restoreSystemProperties(() -> {
        withEnvironmentVariables(
                "CONNECTOR_HTTP_PROXY_HOST",
                "localhost",
                "CONNECTOR_HTTP_PROXY_PORT",
                proxyContainer.getMappedPort(3128).toString(),
                "CONNECTOR_HTTP_PROXY_USER",
                user,
                "CONNECTOR_HTTP_PROXY_PASSWORD",
                password)
            .execute(() -> {
              proxy.stubFor(get(path).willReturn(ok().withBody("Hello, world!")));

              HttpClientRequest request = new HttpClientRequest();
              request.setMethod(HttpMethod.GET);
              request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, path));
              HttpResponse<String> result =
                  httpClient.execute(
                      request, // http://host.testcontainers.internal:33029/protected
                      ResponseMappers.asString());
              assertThat(result).isNotNull();
              assertThat(result.status()).isEqualTo(200);
              assertThat(result.entity()).isEqualTo("Hello, world!");
              assertThat(result.headers().get("Via")).asString().contains("squid");
              proxy.verify(getRequestedFor(urlEqualTo(path)));
            });
      });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid"})
    public void
        shouldThrowException_whenAuthenticationRequiredAndNotProvidedOrInvalidAsSystemProperty(
            String input, WireMockRuntimeInfo wmRuntimeInfo) {
      proxy.stubFor(get("/protected").willReturn(ok().withBody("Hello, world!")));
      setAllSystemProperties();
      System.setProperty("http.proxyUser", input);
      System.setProperty("http.proxyPassword", input);

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/protected"));
      ConnectorException e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asString()));
      assertThat(e.getMessage()).isEqualTo("Proxy Authentication Required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "my-user", "invalid"})
    public void shouldThrowException_whenAuthenticationRequiredAndNotProvidedAsEnvVars(
        String loginData, WireMockRuntimeInfo wmRuntimeInfo) throws Exception {
      restoreSystemProperties(() -> {
        withEnvironmentVariables(
                "CONNECTOR_HTTP_PROXY_HOST",
                "localhost",
                "CONNECTOR_HTTP_PROXY_PORT",
                proxyContainer.getMappedPort(3128).toString(),
                "CONNECTOR_HTTP_PROXY_USER",
                loginData,
                "CONNECTOR_HTTP_PROXY_PASSWORD",
                loginData)
            .execute(() -> {
              proxy.stubFor(get("/protected").willReturn(ok().withBody("Hello, world!")));
              HttpClientRequest request = new HttpClientRequest();
              request.setMethod(HttpMethod.GET);
              request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/protected"));
              ConnectorException e =
                  assertThrows(
                      ConnectorException.class,
                      () -> httpClient.execute(request, ResponseMappers.asString()));
              assertThat(e.getMessage()).isEqualTo("Proxy Authentication Required");
            });
      });
    }

    @Test
    public void shouldAlwaysUseEnvVars_WhenEnvVarAndSystemPropertiesAreProvided(
        WireMockRuntimeInfo wmRuntimeInfo) throws Exception {
      restoreSystemProperties(() -> {
        withEnvironmentVariables(
                "CONNECTOR_HTTP_PROXY_HOST",
                "localhost",
                "CONNECTOR_HTTP_PROXY_PORT",
                proxyContainer.getMappedPort(3128).toString(),
                "CONNECTOR_HTTP_PROXY_USER",
                // Fake user/password to ensure this is used
                // The system properties contain the correct user/password
                "WRONG_USER",
                "CONNECTOR_HTTP_PROXY_PASSWORD",
                "WRONG_PASSWORD")
            .execute(() -> {
              proxy.stubFor(get("/protected").willReturn(ok().withBody("Hello, world!")));
              setAllSystemProperties();

              HttpClientRequest request = new HttpClientRequest();
              request.setMethod(HttpMethod.GET);
              request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/protected"));
              ConnectorException e =
                  assertThrows(
                      ConnectorException.class,
                      () -> httpClient.execute(request, ResponseMappers.asString()));
              assertThat(e.getMessage()).isEqualTo("Proxy Authentication Required");
            });
      });
    }

    @Test
    public void shouldReturn200_whenGetAndProxySet(WireMockRuntimeInfo wmRuntimeInfo) {
      proxy.stubFor(get("/path").willReturn(ok().withBody("Hello, world!")));
      setAllSystemProperties();

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/path"));
      HttpResponse<String> result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      assertThat(result.entity()).isEqualTo("Hello, world!");
      assertThat(result.headers().get("Via")).asString().contains("squid");
      proxy.verify(getRequestedFor(urlEqualTo("/path")));
    }

    @Test
    public void shouldReturn200_whenPostAndProxySet(WireMockRuntimeInfo wmRuntimeInfo) {
      proxy.stubFor(
          post("/path").willReturn(created().withJsonBody(new POJONode(Map.of("key1", "value1")))));
      setAllSystemProperties();

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/path"));
      HttpResponse<JsonNode> result =
          httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);
      var bodyMap = objectMapper.convertValue(result.entity(), Map.class);
      assertThat(bodyMap).isEqualTo(Map.of("key1", "value1"));
      assertThat(result.headers().get("Via")).asString().contains("squid");
      proxy.verify(postRequestedFor(urlEqualTo("/path")));
    }

    @Test
    public void shouldReturn200_whenPutAndProxySet(WireMockRuntimeInfo wmRuntimeInfo) {
      proxy.stubFor(
          put("/path").willReturn(ok().withJsonBody(new POJONode(Map.of("key1", "value1")))));
      setAllSystemProperties();

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.PUT);
      request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/path"));
      HttpResponse<JsonNode> result =
          httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      var bodyMap = objectMapper.convertValue(result.entity(), Map.class);
      assertThat(bodyMap).isEqualTo(Map.of("key1", "value1"));
      assertThat(result.headers().get("Via")).asString().contains("squid");
      proxy.verify(putRequestedFor(urlEqualTo("/path")));
    }

    @Test
    public void shouldReturn200_whenDeleteAndProxySet(WireMockRuntimeInfo wmRuntimeInfo) {
      proxy.stubFor(delete("/path").willReturn(noContent()));
      setAllSystemProperties();

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.DELETE);
      request.setUrl(getWireMockBaseUrlWithPath(wmRuntimeInfo, "/path"));
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(204);
      assertThat(result.headers().get("Via").getFirst()).contains("squid");
      proxy.verify(deleteRequestedFor(urlEqualTo("/path")));
    }

    private String getWireMockBaseUrlWithPath(WireMockRuntimeInfo wmRuntimeInfo, String path) {
      return "http://host.testcontainers.internal:" + proxy.port() + path;
    }
  }

  @Nested
  class EscapeTests {

    @ParameterizedTest
    @EnumSource(HttpMethod.class)
    public void shouldReturn200_whenSpaceInPathAndQueryParameters(
        HttpMethod method, WireMockRuntimeInfo wmRuntimeInfo) {

      stubFor(any(urlEqualTo("/path%20with%20spaces?andQuery=S%C3%A3o%20Paulo")).willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(method);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path with spaces");
      request.setQueryParameters(Map.of("andQuery", "São Paulo"));
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }

    @ParameterizedTest
    @EnumSource(HttpMethod.class)
    public void shouldReturn200_whenSpaceInPathAndQueryParametersInPath(
        HttpMethod method, WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          any(urlEqualTo("/path%20with%20spaces?andQuery=Param%20with%20space"))
              .withQueryParams(Map.of("andQuery", equalTo("Param with space")))
              .willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(method);
      request.setUrl(
          wmRuntimeInfo.getHttpBaseUrl() + "/path with spaces?andQuery=Param with space");
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }

    @ParameterizedTest
    @EnumSource(HttpMethod.class)
    public void shouldReturn200_whenEscapedSpaceInPathAndQueryParametersInPath(
        HttpMethod method, WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          any(urlEqualTo("/path%20with%20spaces?andQuery=Param%20with%20space"))
              .withQueryParams(Map.of("andQuery", equalTo("Param with space")))
              .willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(method);
      request.setUrl(
          wmRuntimeInfo.getHttpBaseUrl() + "/path%20with%20spaces?andQuery=Param with space");
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }

    @ParameterizedTest
    @EnumSource(HttpMethod.class)
    public void shouldKeepOriginalEscaping_whenSkipEscapingIsSet(
        HttpMethod method, WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(any(urlEqualTo("/path%2Fwith%2Fencoding")).willReturn(ok()));
      stubFor(any(urlEqualTo("/path/with/encoding")).willReturn(badRequest()));
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(method);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path%2Fwith%2Fencoding");
      request.setSkipEncoding("true");

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }
  }

  @Nested
  class GetTests {

    @Test
    public void shouldThrowErrorwhenMalformedURLWithNullAuthority() {
      // URL that causes getAuthority() to return null
      var url = "http://0000::1";
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(url);

      ConnectorInputException e =
          assertThrows(
              ConnectorInputException.class,
              () -> httpClient.execute(request, ResponseMappers.asString()));
      assertThat(e.getMessage()).contains("Invalid URL").contains(url);

      // Ensure we're not leaking internal implementation details
      assertThat(e.getMessage()).doesNotContain("URIAuthority");
      assertThat(e.getMessage()).doesNotContain("ClassicHttpRequest");
      assertThat(e.getMessage()).doesNotContain("NullPointerException");
    }

    @Test
    public void shouldThrowErrorwhenMalformedURLWithIllegalScheme() {
      // URL that causes getAuthority() to return null
      var url = "//abc";
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(url);

      ConnectorInputException e =
          assertThrows(
              ConnectorInputException.class,
              () -> httpClient.execute(request, ResponseMappers.asString()));
      assertThat(e.getMessage()).contains("Invalid URL").contains(url);

      // Ensure we're not leaking internal implementation details
      assertThat(e.getMessage()).doesNotContain("URIAuthority");
      assertThat(e.getMessage()).doesNotContain("ClassicHttpRequest");
      assertThat(e.getMessage()).doesNotContain("NullPointerException");
    }

    @Test
    public void shouldReturn200_whenNullHeaders(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(ok()));
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      var headers = new HashMap<String, String>();
      headers.put("Content-Type", null);
      request.setHeaders(headers);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }

    @Test
    public void shouldReturn200_whenNoTimeouts(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(ok()));
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setConnectionTimeoutInSeconds(null);
      request.setReadTimeoutInSeconds(null);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }

    @Test
    public void shouldReturn200WithoutBody_whenEmptyGet(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      assertThat(result.entity()).isNull();
    }

    @Test
    public void shouldReturn200_whenMultipleHeaders(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/path").willReturn(ok().withHeader("my-header", "Test-Value-1", "Test-Value-2")));
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      assertThat(result.headers().get("my-header"))
          .isEqualTo(List.of("Test-Value-1", "Test-Value-2"));
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithBody(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(ok("Hello, world!")));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      String result = httpClient.execute(request, ResponseMappers.asString()).entity();
      assertThat(result).isEqualTo("Hello, world!");
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithBodyJSON(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/path")
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("name", "John")
                              .put("age", 30)
                              .putNull("message"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setHeaders(Map.of("Accept", "application/json"));
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      var body = result.entity();
      assertThat(body.get("name").asText()).isEqualTo("John");
      assertThat(body.get("age").asInt()).isEqualTo(30);
      assertThat(body.get("message").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "text/plain"})
    public void shouldReturn200WithBody_whenGetWithQuotedBodyString(
        String acceptHeader, WireMockRuntimeInfo wmRuntimeInfo) throws Exception {
      stubFor(post("/path").willReturn(ok().withBody("\"Hello, world\"")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(Map.of("Accept", acceptHeader));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      String result = httpClient.execute(request, ResponseMappers.asString()).entity();
      assertThat(result).isEqualTo("\"Hello, world\"");
    }

    @ParameterizedTest
    @EnumSource(HttpMethod.class)
    public void shouldReturn200WithBody_whenGetWithBodyXML(
        HttpMethod method, WireMockRuntimeInfo wmRuntimeInfo) {
      var xml =
          "<note>\n"
              + "  <to>Tove</to>\n"
              + "  <from>Jani</from>\n"
              + "  <heading>Reminder</heading>\n"
              + "  <body>Don't forget me this weekend!</body>\n"
              + "</note>";
      stubFor(any(urlEqualTo("/path?format=xml")).willReturn(ok().withBody(xml)));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(method);
      request.setQueryParameters(Map.of("format", "xml"));
      request.setHeaders(Map.of("Accept", "application/xml"));
      String result = httpClient.execute(request, ResponseMappers.asString()).entity();
      assertThat(result).isEqualTo(xml);
    }

    @Test
    public void shouldReturn500_whenGetWithInvalidBody(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(serverError().withStatusMessage("Invalid JSON")));
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      ConnectorException e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asString()));
      assertThat(e.getErrorCode()).isEqualTo("500");
      assertThat(e.getMessage()).contains("Invalid JSON");
    }

    @Test
    public void shouldReturn404_whenGetWithNonExistingPath(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(notFound().withBody("Not Found: /path")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      ConnectorException e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asString()));
      assertThat(e.getErrorCode()).isEqualTo("404");
      assertThat(e.getMessage()).contains("Not Found");
      assertThat(((Map) e.getErrorVariables().get("response")).get("body"))
          .isEqualTo("Not Found: /path");
    }

    @Test
    public void shouldReturn408_whenGetWithTimeout(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(ok().withFixedDelay(2000)));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setReadTimeoutInSeconds(1);
      ConnectorException e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asVoid()));
      assertThat(e.getErrorCode()).isEqualTo(String.valueOf(HttpStatus.SC_REQUEST_TIMEOUT));
      assertThat(e.getMessage())
          .contains(
              "The request timed out. Please try increasing the read and connection timeouts.");
    }

    @Test
    public void shouldReturn408WithRootCause_whenConnectionIsResetByPeer(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      ConnectorException e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asString()));
      assertThat(e.getErrorCode()).isEqualTo(String.valueOf(HttpStatus.SC_REQUEST_TIMEOUT));
      assertThat(e.getMessage())
          .isEqualTo(
              "An error occurred while executing the request, or the connection was aborted: "
                  + "Connection reset");
      assertThat(e.getCause()).isInstanceOf(IOException.class);
    }

    @Test
    public void shouldReturn408WithRootCause_whenStreamingConnectionIsResetByPeer(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(get("/path").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      ConnectorException e =
          assertThrows(ConnectorException.class, () -> httpClient.executeStreaming(request));
      assertThat(e.getErrorCode()).isEqualTo(String.valueOf(HttpStatus.SC_REQUEST_TIMEOUT));
      assertThat(e.getMessage())
          .isEqualTo(
              "An error occurred while executing the request, or the connection was aborted: "
                  + "Connection reset");
      assertThat(e.getCause()).isInstanceOf(IOException.class);
    }
  }

  @Nested
  class PostTests {

    @Test
    public void shouldReturn201WithoutBody_whenEmptyPost(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);
    }

    @Test
    public void shouldReturn201WithBody_whenPostBody(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(Map.of("header", "headerValue"));
      var bodyMap = new HashMap<>();
      bodyMap.put("key1", "value1");
      bodyMap.put("nullKey", null);
      request.setBody(bodyMap);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("application/json"))
              .withHeader("header", equalTo("headerValue"))
              .withRequestBody(
                  equalTo(
                      StringEscapeUtils.unescapeJson("{\"key1\":\"value1\",\"nullKey\":null}"))));
    }

    @Test
    public void shouldReturn201WithBody_whenPostBodyURLEncoded(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(
          Map.of(HttpHeaders.CONTENT_TYPE, ContentType.APPLICATION_FORM_URLENCODED.getMimeType()));
      request.setBody(Map.of("key1", "value1", "key2", "value2"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
              .withRequestBody(
                  and(containing("key1=value1"), containing("&"), containing("key2=value2"))));
    }

    @Test
    public void shouldReturn201WithBody_whenPostBodyMultiPart(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").withMultipartRequestBody(aMultipart()).willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(
          Map.of(HttpHeaders.CONTENT_TYPE, ContentType.MULTIPART_FORM_DATA.getMimeType()));
      request.setBody(Map.of("key1", "value1", "key2", "value2"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader(
                  "Content-Type", and(containing("multipart/form-data"), containing("boundary=")))
              .withRequestBodyPart(
                  new MultipartValuePatternBuilder()
                      .withName("key1")
                      .withBody(equalTo("value1"))
                      .build())
              .withRequestBodyPart(
                  new MultipartValuePatternBuilder()
                      .withName("key2")
                      .withBody(equalTo("value2"))
                      .build()));
    }

    @Test
    public void shouldReturn201WithBody_whenPostBodyMultiPartWithBoundaryProvided(
        WireMockRuntimeInfo wmRuntimeInfo) throws IOException {
      stubFor(post("/path").withMultipartRequestBody(aMultipart()).willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(
          Map.of(
              HttpHeaders.CONTENT_TYPE,
              "multipart/form-data; charset=ISO-8859-1; boundary=g7wNbtOKHnEq4vnSoWdDYS88OICfGHzBA68DqmJS"));
      request.setBody(Map.of("key1", "value1", "key2", "value2"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader(
                  "Content-Type",
                  and(
                      containing("multipart/form-data"),
                      containing("boundary=g7wNbtOKHnEq4vnSoWdDYS88OICfGHzBA68DqmJS")))
              .withRequestBodyPart(
                  new MultipartValuePatternBuilder()
                      .withName("key1")
                      .withBody(equalTo("value1"))
                      .build())
              .withRequestBodyPart(
                  new MultipartValuePatternBuilder()
                      .withName("key2")
                      .withBody(equalTo("value2"))
                      .build()));
    }

    @Test
    public void shouldSendUtf8AndOmitConflictingCharset_whenPostBodyMultiPartWithCustomBoundary(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/multipart-custom-boundary").willReturn(created()));

      String value = "Grüße 日本";
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("language_code", value);
      body.put("keyterms", List.of(value, "مرحبا 😀"));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(
          Map.of(
              HttpHeaders.CONTENT_TYPE,
              "multipart/form-data; charset=ISO-8859-1; boundary=MyCustomBoundary"));
      request.setBody(body);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/multipart-custom-boundary");

      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result.status()).isEqualTo(201);

      List<LoggedRequest> requests =
          findAll(postRequestedFor(urlEqualTo("/multipart-custom-boundary")));
      assertThat(requests).hasSize(1);
      LoggedRequest received = requests.getFirst();

      ContentType actualContentType =
          ContentType.parse(received.getHeader(HttpHeaders.CONTENT_TYPE));
      assertThat(actualContentType.getMimeType())
          .isEqualTo(ContentType.MULTIPART_FORM_DATA.getMimeType());
      assertThat(actualContentType.getParameter("boundary")).isEqualTo("MyCustomBoundary");
      assertThat(actualContentType.getCharset()).isNull();

      assertThat(received.getBody())
          .startsWith("--MyCustomBoundary\r\n".getBytes(StandardCharsets.US_ASCII))
          .endsWith("\r\n--MyCustomBoundary--\r\n".getBytes(StandardCharsets.US_ASCII));
      assertThat(received.getPart("language_code").getBody().asBytes())
          .isEqualTo(value.getBytes(StandardCharsets.UTF_8));
      assertThat(received.getParts())
          .filteredOn(part -> "keyterms".equals(part.getName()))
          .extracting(part -> part.getBody().asBytes())
          .containsExactly(
              value.getBytes(StandardCharsets.UTF_8), "مرحبا 😀".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void shouldGenerateBoundaryAndSendUtf8_whenPostBodyMultiPartWithMixedCaseContentType(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/multipart-mixed-case").willReturn(created()));

      String value = "Grüße 日本";
      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(Map.of("Content-Type", "MULTIPART/FORM-DATA"));
      request.setBody(Map.of("language_code", value));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/multipart-mixed-case");

      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result.status()).isEqualTo(201);

      List<LoggedRequest> requests = findAll(postRequestedFor(urlEqualTo("/multipart-mixed-case")));
      assertThat(requests).hasSize(1);
      LoggedRequest received = requests.getFirst();

      ContentType actualContentType =
          ContentType.parse(received.getHeader(HttpHeaders.CONTENT_TYPE));
      String boundary = actualContentType.getParameter("boundary");
      assertThat(actualContentType.getMimeType())
          .isEqualTo(ContentType.MULTIPART_FORM_DATA.getMimeType());
      assertThat(boundary).isNotBlank();
      assertThat(actualContentType.getCharset()).isNull();
      assertThat(received.getPart("language_code").getBody().asBytes())
          .isEqualTo(value.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void shouldReturn201WithBody_whenPostBodyTextPlainWithStringBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(Map.of(HttpHeaders.CONTENT_TYPE, ContentType.TEXT_PLAIN.getMimeType()));
      request.setBody("Hello, world!");
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("text/plain"))
              .withRequestBody(equalTo("Hello, world!")));
    }

    @Test
    public void shouldReturn201WithBody_whenPostBodyTextPlainWithIntegerBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(Map.of(HttpHeaders.CONTENT_TYPE, ContentType.TEXT_PLAIN.getMimeType()));
      request.setBody(123);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("text/plain"))
              .withRequestBody(equalTo("123")));
    }

    @Test
    public void shouldReturn200WithBody_whenPostBodyTextPlainWithBooleanBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(post("/path").willReturn(created()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.POST);
      request.setHeaders(Map.of(HttpHeaders.CONTENT_TYPE, ContentType.TEXT_PLAIN.getMimeType()));
      request.setBody(true);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(201);

      verify(
          postRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("text/plain"))
              .withRequestBody(equalTo("true")));
    }
  }

  @Nested
  class DeleteTests {
    @Test
    public void shouldReturn204WithoutBody_whenDelete(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(delete("/path/id").willReturn(noContent()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.DELETE);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path/id");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.entity()).isNull();
      assertThat(result.status()).isEqualTo(204);
    }
  }

  @Nested
  class PutTests {
    @Test
    public void shouldReturn200WithoutBody_whenEmptyPut(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(put("/path").willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.PUT);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
    }

    @Test
    public void shouldReturn200WithBody_whenPutBody(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(put("/path").willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.PUT);
      request.setHeaders(Map.of("header", "headerValue"));
      request.setBody(Map.of("key1", "value1"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);

      verify(
          putRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("application/json"))
              .withHeader("header", equalTo("headerValue"))
              .withRequestBody(equalTo(StringEscapeUtils.unescapeJson("{\"key1\":\"value1\"}"))));
    }

    @Test
    public void shouldReturn200WithBody_whenPutBodyURLEncoded(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(put("/path").willReturn(ok()));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.PUT);
      request.setHeaders(
          Map.of(HttpHeaders.CONTENT_TYPE, ContentType.APPLICATION_FORM_URLENCODED.getMimeType()));
      request.setBody(Map.of("key1", "value1", "key2", "value2"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asVoid());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);

      verify(
          putRequestedFor(urlEqualTo("/path"))
              .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
              .withRequestBody(
                  and(containing("key1=value1"), containing("&"), containing("key2=value2"))));
    }

    @Test
    public void shouldReturn200WithBody_whenPutBodyTextPlainWithStringBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(put("/path").willReturn(ok().withBody("Hello, world updated!")));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.PUT);
      request.setHeaders(Map.of(HttpHeaders.CONTENT_TYPE, ContentType.TEXT_PLAIN.getMimeType()));
      request.setBody("Hello, world!");
      String result = httpClient.execute(request, ResponseMappers.asString()).entity();
      assertThat(result).isEqualTo("Hello, world updated!");
    }

    @Test
    public void shouldReturn200WithBody_whenPutBodyTextPlainWithIntegerBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(put("/path").willReturn(ok().withBody("123")));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.PUT);
      request.setHeaders(Map.of(HttpHeaders.CONTENT_TYPE, ContentType.TEXT_PLAIN.getMimeType()));
      request.setBody(123);
      String result = httpClient.execute(request, ResponseMappers.asString()).entity();
      assertThat(result).isEqualTo("123");
    }
  }

  @Nested
  class AuthenticationTests {

    @BeforeEach
    void resetOAuthTokenCache() {
      OAuthTokenCacheHolder.get().invalidateAll();
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithBasicAuth(WireMockRuntimeInfo wmRuntimeInfo) {
      var jsonNodeBody =
          JsonNodeFactory.instance
              .objectNode()
              .put("name", "John")
              .put("age", 30)
              .putNull("message");
      stubFor(
          get("/path")
              .withBasicAuth("user", "password")
              .willReturn(ok().withJsonBody(jsonNodeBody)));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setHeaders(Map.of("Accept", "application/json"));
      request.setAuthentication(new BasicAuthentication("user", "password"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      var body = result.entity();
      assertThat(body.get("name").asText()).isEqualTo("John");
      assertThat(body.get("age").asInt()).isEqualTo(30);
      assertThat(body.get("message").isNull()).isTrue();
    }

    @Test
    public void shouldReturn401_whenGetWithWrongBasicAuth(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/path")
              .withBasicAuth("user", "password")
              .willReturn(unauthorized().withBody("Unauthorized")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setAuthentication(new BasicAuthentication("user", "password"));
      ConnectorException e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asVoid()));
      assertThat(e.getErrorCode()).isEqualTo("401");
      assertThat(e.getMessage()).contains("Unauthorized");
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithBearerAuth(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer token"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("name", "John")
                              .put("age", 30)
                              .putNull("message"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(new BearerAuthentication("token"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      var body = result.entity();

      assertThat(body.get("name").asText()).isEqualTo("John");
      assertThat(body.get("age").asInt()).isEqualTo(30);
      assertThat(body.get("message").isNull()).isTrue();
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithApiKeyAuthInHeaders(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/path")
              .withHeader("theName", equalTo("theValue"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("name", "John")
                              .put("age", 30)
                              .putNull("message"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new ApiKeyAuthentication(ApiKeyLocation.HEADERS, "theName", "theValue"));
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      var body = result.entity();

      assertThat(body.get("name").asText()).isEqualTo("John");
      assertThat(body.get("age").asInt()).isEqualTo(30);
      assertThat(body.get("message").isNull()).isTrue();
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithApiKeyAuthInQueryParams(
        WireMockRuntimeInfo wmRuntimeInfo) throws Exception {
      stubFor(
          get(urlPathEqualTo("/path"))
              .withQueryParam("theName", equalTo("theValue"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("name", "John")
                              .put("age", 30)
                              .putNull("message"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new ApiKeyAuthentication(ApiKeyLocation.QUERY, "theName", "theValue"));
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      var body = result.entity();

      assertThat(body.get("name").asText()).isEqualTo("John");
      assertThat(body.get("age").asInt()).isEqualTo(30);
      assertThat(body.get("message").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {OAuthConstants.BASIC_AUTH_HEADER, OAuthConstants.CREDENTIALS_BODY})
    public void shouldReturn200WithBody_whenGetWithOAuthAndCredentialsInBody(
        String credentialsLocation, WireMockRuntimeInfo wmRuntimeInfo) throws Exception {
      createAuthServer(credentialsLocation);
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer token"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("name", "John")
                              .put("age", 30)
                              .putNull("message"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theAudience",
              credentialsLocation,
              "read:resource"));
      var result = httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      var body = result.entity();
      assertThat(body.get("name").asText()).isEqualTo("John");
      assertThat(body.get("age").asInt()).isEqualTo(30);
      assertThat(body.get("message").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {OAuthConstants.BASIC_AUTH_HEADER, OAuthConstants.CREDENTIALS_BODY})
    public void shouldReturn401_whenGetWithOAuthReturns401(
        String credentialsLocation, WireMockRuntimeInfo wmRuntimeInfo) throws Exception {
      createFailingAuthServer(credentialsLocation);
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer token"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("name", "John")
                              .put("age", 30)
                              .putNull("message"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theAudience",
              credentialsLocation,
              "read:resource"));
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      var e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asVoid()));
      assertThat(e).isNotNull();
      assertThat(e.getErrorCode()).isEqualTo("401");
      assertThat(e.getMessage()).contains("Unauthorized");
    }

    @Test
    public void shouldCacheOAuthToken_andReuseOnSecondRequest(WireMockRuntimeInfo wmRuntimeInfo) {
      createAuthServer(OAuthConstants.CREDENTIALS_BODY);
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer token"))
              .willReturn(
                  ok().withJsonBody(JsonNodeFactory.instance.objectNode().put("result", "ok"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theAudience",
              OAuthConstants.CREDENTIALS_BODY,
              "read:resource"));

      // First request — should fetch a new token from the OAuth server
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));

      // Second request — token should come from cache, no second call to /oauth
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));

      // The OAuth endpoint should have been called exactly once
      verify(1, postRequestedFor(urlEqualTo("/oauth")));
    }

    @Test
    public void shouldNotCacheOAuthToken_whenExpiresInIsAbsent(WireMockRuntimeInfo wmRuntimeInfo) {
      // OAuth server returns a token without expires_in
      stubFor(
          post("/oauth")
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("access_token", "token-no-expiry")
                              .put("token_type", "Bearer"))));
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer token-no-expiry"))
              .willReturn(
                  ok().withJsonBody(JsonNodeFactory.instance.objectNode().put("result", "ok"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theAudience",
              OAuthConstants.CREDENTIALS_BODY,
              "read:resource"));

      // First request
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));

      // Second request — token should NOT be cached, so /oauth is called again
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));

      // The OAuth endpoint should have been called twice
      verify(2, postRequestedFor(urlEqualTo("/oauth")));
    }

    @Test
    public void shouldFetchNewToken_afterCacheInvalidation(WireMockRuntimeInfo wmRuntimeInfo) {
      createAuthServer(OAuthConstants.CREDENTIALS_BODY);
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer token"))
              .willReturn(
                  ok().withJsonBody(JsonNodeFactory.instance.objectNode().put("result", "ok"))));

      var oauthAuth =
          new OAuthAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theAudience",
              OAuthConstants.CREDENTIALS_BODY,
              "read:resource");

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(oauthAuth);

      // First request — fetches token
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      verify(1, postRequestedFor(urlEqualTo("/oauth")));

      // Invalidate the cached token
      OAuthTokenCacheHolder.get()
          .invalidate(
              (io.camunda.connector.http.client.model.auth.OAuthAuthentication)
                  request.getAuthentication());

      // Second request — should fetch a new token after invalidation
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      verify(2, postRequestedFor(urlEqualTo("/oauth")));
    }

    @Test
    public void shouldReturn200WithBody_whenGetWithOAuthRefreshToken(
        WireMockRuntimeInfo wmRuntimeInfo) {
      createRefreshTokenAuthServer();
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer refreshed-token"))
              .willReturn(
                  ok().withJsonBody(JsonNodeFactory.instance.objectNode().put("result", "ok"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthRefreshTokenAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theRefreshToken",
              "read:resource"));

      var result =
          httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper)).entity();
      assertThat(result.get("result").asText()).isEqualTo("ok");
      verify(1, postRequestedFor(urlEqualTo("/oauth")));
    }

    @Test
    public void shouldThrowRefreshTokenExpired_whenAuthServerReturnsInvalidGrantBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      // Non-RFC-compliant but observed: IdP returns 200 with an OAuth error body.
      // RFC-compliant 4xx responses are already covered by the generic HTTP-error path.
      stubFor(
          post("/oauth")
              .willReturn(
                  ok().withHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                      .withBody(
                          "{\"error\":\"invalid_grant\",\"error_description\":\"AADSTS70008: Refresh token expired.\"}")));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthRefreshTokenAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theRefreshToken",
              null));

      var e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asVoid()));
      assertThat(e.getErrorCode()).isEqualTo("OAUTH_REFRESH_TOKEN_EXPIRED");
      assertThat(e.getMessage()).contains("re-authorization is required");
      assertThat(e.getMessage()).contains("AADSTS70008");
    }

    @Test
    public void shouldThrowInteractionRequired_whenAuthServerReturnsInteractionRequiredBody(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          post("/oauth")
              .willReturn(
                  ok().withHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                      .withBody(
                          "{\"error\":\"interaction_required\",\"error_description\":\"User must re-authenticate.\"}")));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthRefreshTokenAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theRefreshToken",
              null));

      var e =
          assertThrows(
              ConnectorException.class,
              () -> httpClient.execute(request, ResponseMappers.asVoid()));
      assertThat(e.getErrorCode()).isEqualTo("OAUTH_INTERACTION_REQUIRED");
      assertThat(e.getMessage()).contains("User must re-authenticate");
    }

    @Test
    public void shouldCacheOAuthRefreshToken_andReuseOnSecondRequest(
        WireMockRuntimeInfo wmRuntimeInfo) {
      createRefreshTokenAuthServer();
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer refreshed-token"))
              .willReturn(
                  ok().withJsonBody(JsonNodeFactory.instance.objectNode().put("result", "ok"))));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthRefreshTokenAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theRefreshToken",
              "read:resource"));

      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));

      verify(1, postRequestedFor(urlEqualTo("/oauth")));
    }

    @Test
    public void shouldFetchNewToken_afterRefreshTokenCacheInvalidation(
        WireMockRuntimeInfo wmRuntimeInfo) {
      createRefreshTokenAuthServer();
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer refreshed-token"))
              .willReturn(
                  ok().withJsonBody(JsonNodeFactory.instance.objectNode().put("result", "ok"))));

      var refreshAuth =
          new OAuthRefreshTokenAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              "clientSecret",
              "theRefreshToken",
              "read:resource");

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(refreshAuth);

      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      verify(1, postRequestedFor(urlEqualTo("/oauth")));

      OAuthTokenCacheHolder.get().invalidate(refreshAuth);

      httpClient.execute(request, ResponseMappers.asJsonNode(() -> objectMapper));
      verify(2, postRequestedFor(urlEqualTo("/oauth")));
    }

    @Test
    public void shouldOmitClientSecretAndScopes_whenBlank(WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          post("/oauth")
              .withHeader(
                  HttpHeaders.CONTENT_TYPE,
                  equalTo(ContentType.APPLICATION_FORM_URLENCODED.getMimeType()))
              .withFormParam("grant_type", equalTo("refresh_token"))
              .withFormParam("client_id", equalTo("clientId"))
              .withFormParam("refresh_token", equalTo("theRefreshToken"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("access_token", "refreshed-token")
                              .put("token_type", "Bearer")
                              .put("expires_in", 3600))));
      stubFor(
          get("/path")
              .withHeader("Authorization", equalTo("Bearer refreshed-token"))
              .willReturn(ok().withBody("ok")));

      HttpClientRequest request = new HttpClientRequest();
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/path");
      request.setMethod(HttpMethod.GET);
      request.setAuthentication(
          new OAuthRefreshTokenAuthentication(
              wmRuntimeInfo.getHttpBaseUrl() + "/oauth",
              "clientId",
              null,
              "theRefreshToken",
              null));

      httpClient.execute(request, ResponseMappers.asString());

      verify(
          1,
          postRequestedFor(urlEqualTo("/oauth"))
              .withRequestBody(notMatching(".*client_secret.*"))
              .withRequestBody(notMatching(".*scope.*")));
    }

    private void createRefreshTokenAuthServer() {
      stubFor(
          post("/oauth")
              .withHeader(
                  HttpHeaders.CONTENT_TYPE,
                  equalTo(ContentType.APPLICATION_FORM_URLENCODED.getMimeType()))
              .withFormParam("grant_type", equalTo("refresh_token"))
              .withFormParam("client_id", equalTo("clientId"))
              .withFormParam("client_secret", equalTo("clientSecret"))
              .withFormParam("refresh_token", equalTo("theRefreshToken"))
              .withFormParam("scope", equalTo("read:resource"))
              .willReturn(
                  ok().withJsonBody(
                          JsonNodeFactory.instance
                              .objectNode()
                              .put("access_token", "refreshed-token")
                              .put("token_type", "Bearer")
                              .put("expires_in", 3600))));
    }

    private void createAuthServer(String credentialsLocation) {
      var request =
          post("/oauth")
              .withHeader(
                  HttpHeaders.CONTENT_TYPE,
                  equalTo(ContentType.APPLICATION_FORM_URLENCODED.getMimeType()))
              .withFormParam("grant_type", equalTo("client_credentials"))
              .withFormParam("audience", equalTo("theAudience"))
              .withFormParam("scope", equalTo("read:resource"));
      if (OAuthConstants.CREDENTIALS_BODY.equals(credentialsLocation)) {
        request
            .withFormParam("client_id", equalTo("clientId"))
            .withFormParam("client_secret", equalTo("clientSecret"));
      } else {
        request.withBasicAuth("clientId", "clientSecret");
      }
      stubFor(
          request.willReturn(
              ok().withJsonBody(
                      JsonNodeFactory.instance
                          .objectNode()
                          .put("access_token", "token")
                          .put("token_type", "Bearer")
                          .put("expires_in", 3600))));
    }

    private void createFailingAuthServer(String credentialsLocation) {
      var request =
          post("/oauth")
              .withHeader(
                  HttpHeaders.CONTENT_TYPE,
                  equalTo(ContentType.APPLICATION_FORM_URLENCODED.getMimeType()))
              .withFormParam("grant_type", equalTo("client_credentials"))
              .withFormParam("audience", equalTo("theAudience"))
              .withFormParam("scope", equalTo("read:resource"));
      if (OAuthConstants.CREDENTIALS_BODY.equals(credentialsLocation)) {
        request
            .withFormParam("client_id", equalTo("clientId"))
            .withFormParam("client_secret", equalTo("clientSecret"));
      } else {
        request.withBasicAuth("clientId", "clientSecret");
      }
      stubFor(request.willReturn(unauthorized().withBody("Unauthorized")));
    }
  }

  @Nested
  class RedirectTests {

    @Test
    public void shouldReturn302_whenFollowRedirectsDisabledAndServerRedirects(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/redirect")
              .willReturn(temporaryRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/target")));
      stubFor(get("/target").willReturn(ok().withBody("Redirected response")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/redirect");
      request.setFollowRedirects(false);

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(302);
      assertThat(result.headers()).containsKey("Location");
    }

    @Test
    public void shouldReturn302ByDefault_whenServerRedirectsAndFollowRedirectsNotSet(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/redirect")
              .willReturn(temporaryRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/target")));
      stubFor(get("/target").willReturn(ok().withBody("Redirected response")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/redirect");

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(302);
      assertThat(result.headers()).containsKey("Location");
    }

    @Test
    public void shouldReturn200_whenFollowRedirectsEnabledAndServerRedirects(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/redirect")
              .willReturn(temporaryRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/target")));
      stubFor(get("/target").willReturn(ok().withBody("Redirected response")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/redirect");
      request.setFollowRedirects(true);

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      assertThat(result.entity()).isEqualTo("Redirected response");
    }

    @Test
    public void shouldReturn200_whenFollowRedirectsEnabledAndServerRedirectsMultipleTimes(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/redirect1")
              .willReturn(temporaryRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/redirect2")));
      stubFor(
          get("/redirect2")
              .willReturn(temporaryRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/target")));
      stubFor(get("/target").willReturn(ok().withBody("Final response")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/redirect1");
      request.setFollowRedirects(true);

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      assertThat(result.entity()).isEqualTo("Final response");
    }

    @Test
    public void shouldReturn301_whenFollowRedirectsDisabledAndServerRedirectsPermanently(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/old-path")
              .willReturn(permanentRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/new-path")));
      stubFor(get("/new-path").willReturn(ok().withBody("New location")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/old-path");
      request.setFollowRedirects(false);

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(301);
      assertThat(result.headers()).containsKey("Location");
    }

    @Test
    public void shouldReturn200_whenFollowRedirectsEnabledAndServerRedirectsPermanently(
        WireMockRuntimeInfo wmRuntimeInfo) {
      stubFor(
          get("/old-path")
              .willReturn(permanentRedirect(wmRuntimeInfo.getHttpBaseUrl() + "/new-path")));
      stubFor(get("/new-path").willReturn(ok().withBody("New location")));

      HttpClientRequest request = new HttpClientRequest();
      request.setMethod(HttpMethod.GET);
      request.setUrl(wmRuntimeInfo.getHttpBaseUrl() + "/old-path");
      request.setFollowRedirects(true);

      var result = httpClient.execute(request, ResponseMappers.asString());
      assertThat(result).isNotNull();
      assertThat(result.status()).isEqualTo(200);
      assertThat(result.entity()).isEqualTo("New location");
    }
  }
}
