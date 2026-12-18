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
package io.camunda.connector.http.rest;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.apache.http.entity.ContentType.APPLICATION_JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.admin.model.ServeEventQuery;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.secret.SecretContext;
import io.camunda.connector.api.secret.SecretProvider;
import io.camunda.connector.http.base.model.HttpCommonResult;
import io.camunda.connector.http.base.model.auth.BearerAuthentication;
import io.camunda.connector.http.rest.model.HttpJsonRequest;
import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import io.camunda.connector.validation.impl.DefaultValidationProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@WireMockTest(httpPort = 8086)
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class HttpJsonFunctionTest extends BaseTest {

  private static final String SUCCESS_CASES_RESOURCE_PATH =
      "src/test/resources/requests/success-test-cases.json";
  private static final String FAIL_CASES_RESOURCE_PATH =
      "src/test/resources/requests/fail-test-cases.json";

  private HttpJsonFunction functionUnderTest;

  private static Stream<String> successCases() throws IOException {
    return loadTestCasesFromResourceFile(SUCCESS_CASES_RESOURCE_PATH);
  }

  private static Stream<String> failCases() throws IOException {
    return loadTestCasesFromResourceFile(FAIL_CASES_RESOURCE_PATH);
  }

  @BeforeEach
  public void setup() {
    functionUnderTest = new HttpJsonFunction();
    stubFor(
        any(urlPathEqualTo("/http-endpoint"))
            .willReturn(aResponse().withHeader("Content-Type", "application/json")));
  }

  @ParameterizedTest(name = "Executing test case: {0}")
  @MethodSource("successCases")
  void shouldReturnResult_WhenExecuted(final String input) throws Exception {
    var functionCallResponseAsObject = arrange(input);

    assertThat(functionCallResponseAsObject.headers())
        .containsValue(APPLICATION_JSON.getMimeType());
  }

  @ParameterizedTest(name = "Executing test case: {0}")
  @MethodSource("failCases")
  void shouldReturnFallbackResult_WhenMalformedRequest(final String input) {
    final var context =
        OutboundConnectorContextBuilder.create()
            .variables(input)
            .validation(new DefaultValidationProvider())
            .secrets(new StaticSecretProvider("foo"))
            .build();

    // when
    var exceptionThrown = catchException(() -> functionUnderTest.execute(context));

    // then
    assertThat(exceptionThrown)
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("ValidationException");
  }

  @Test
  void execute_shouldReturnNullFieldWhenResponseWithContainNullField() throws Exception {
    // given request, and response body with null field value
    final var request =
        "{ \"method\": \"get\", \"url\": \"http://localhost:8086/http-endpoint\",\"authentication\": { \"type\": \"noAuth\" } }";
    final var response =
        "{ \"createdAt\": \"2022-10-10T05:03:14.723Z\", \"name\": \"Marvin Cremin\",\"unknown\": null, \"id\": \"1\" }";
    stubFor(any(urlPathEqualTo("/http-endpoint")).willReturn(aResponse().withBody(response)));

    final var context =
        OutboundConnectorContextBuilder.create().includeAllValidators().variables(request).build();
    // when connector execute
    var functionCallResponseAsObject = functionUnderTest.execute(context);
    // then null field 'unknown' exists in response body and has a null value
    var asJsonObject =
        objectMapper.convertValue(
            ((HttpCommonResult) functionCallResponseAsObject).body(), JsonNode.class);
    assertThat(asJsonObject.has("unknown")).isTrue();
    assertThat(asJsonObject.get("unknown").isNull()).isTrue();
  }

  @Test
  void execute_shouldSendNullFieldWhenRequestContainsNullField() throws JsonProcessingException {
    // given request, and response body with null field value
    final var request =
        "{ \"method\": \"put\", \"url\": \"http://localhost:8086/http-endpoint\",\"authentication\": { \"type\": \"noAuth\" }, \"body\" : { \"test\": 2, \"second\" : null}, \"ignoreNullValues\" : false }";

    UUID uuid = UUID.randomUUID();
    stubFor(
        put(urlPathEqualTo("/http-endpoint")).willReturn(aResponse().withStatus(200)).withId(uuid));

    final var context =
        OutboundConnectorContextBuilder.create().includeAllValidators().variables(request).build();
    functionUnderTest.execute(context);

    List<ServeEvent> allServeEvents = getAllServeEvents(ServeEventQuery.forStubMapping(uuid));
    assertThat(allServeEvents).hasSize(1);
    String body = allServeEvents.getFirst().getRequest().getBodyAsString();
    JsonNode jsonBody = objectMapper.readValue(body, JsonNode.class);
    assertThat(jsonBody.has("test")).isTrue();
    assertThat(jsonBody.has("second")).isTrue();
  }

  @Test
  void execute_shouldSendMultipartTextFieldsAsUtf8() throws Exception {
    String request =
        """
        {
          "method": "post",
          "url": "http://localhost:8086/http-endpoint",
          "authentication": { "type": "noAuth" },
          "headers": { "Content-Type": "multipart/form-data" },
          "body": {
            "language_code": "Grüße 日本",
            "keyterms": ["Grüße 日本", "مرحبا 😀"]
          }
        }
        """;

    UUID uuid = UUID.randomUUID();
    stubFor(
        post(urlPathEqualTo("/http-endpoint"))
            .willReturn(aResponse().withStatus(200))
            .withId(uuid));

    arrange(request);

    List<ServeEvent> allServeEvents = getAllServeEvents(ServeEventQuery.forStubMapping(uuid));
    assertThat(allServeEvents).hasSize(1);

    LoggedRequest received = allServeEvents.getFirst().getRequest();
    ContentType actualContentType = ContentType.parse(received.getHeader(HttpHeaders.CONTENT_TYPE));
    String boundary = actualContentType.getParameter("boundary");
    assertThat(actualContentType.getMimeType())
        .isEqualTo(ContentType.MULTIPART_FORM_DATA.getMimeType());
    assertThat(boundary).isNotBlank();
    assertThat(actualContentType.getCharset()).isNull();

    byte[] rawBody = received.getBody();
    assertThat(rawBody)
        .startsWith(("--" + boundary + "\r\n").getBytes(StandardCharsets.US_ASCII))
        .endsWith(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));

    assertThat(received.getPart("language_code")).isNotNull();
    assertThat(received.getPart("language_code").getBody().asBytes())
        .isEqualTo("Grüße 日本".getBytes(StandardCharsets.UTF_8));

    assertThat(received.getParts())
        .filteredOn(part -> "keyterms".equals(part.getName()))
        .extracting(part -> part.getBody().asBytes())
        .containsExactly(
            "Grüße 日本".getBytes(StandardCharsets.UTF_8),
            "مرحبا 😀".getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void execute_shouldNotSendNullFieldWhenRequestContainsNullField() throws JsonProcessingException {
    // given request, and response body with null field value
    final var request =
        "{ \"method\": \"put\", \"url\": \"http://localhost:8086/http-endpoint\",\"authentication\": { \"type\": \"noAuth\" }, \"body\" : { \"test\": 2, \"second\" : null}, \"ignoreNullValues\" : true }";

    UUID uuid = UUID.randomUUID();
    stubFor(
        put(urlPathEqualTo("/http-endpoint")).willReturn(aResponse().withStatus(200)).withId(uuid));

    final var context =
        OutboundConnectorContextBuilder.create().includeAllValidators().variables(request).build();
    functionUnderTest.execute(context);

    List<ServeEvent> allServeEvents = getAllServeEvents(ServeEventQuery.forStubMapping(uuid));
    assertThat(allServeEvents).hasSize(1);
    String body = allServeEvents.getFirst().getRequest().getBodyAsString();
    JsonNode jsonBody = objectMapper.readValue(body, JsonNode.class);
    assertThat(jsonBody.has("test")).isTrue();
    assertThat(jsonBody.has("second")).isFalse();
  }

  /**
   * Guards the {@code @Valid} cascade on the bound credential: validation must descend through
   * {@code authenticationConfiguration -> RestAuthenticationConfiguration.authentication ->
   * BearerAuthentication} so a credential carrying a blank token (which {@code @NotEmpty} forbids)
   * is rejected the same way inline authentication would be. Runs through the real runtime
   * validation path ({@code bindVariables}) with no inline {@code authentication} present at all -
   * the shape Modeler sends once the fallback fields are hidden by the isEmpty condition.
   */
  @Test
  void credentialWithBlankTokenIsRejectedByCascadingValidation() {
    String variables =
        """
        {
          "method": "get",
          "url": "http://localhost:8086/http-endpoint",
          "authenticationConfiguration": {
            "authentication": { "type": "bearer", "token": "" },
            "url": "http://localhost:8086/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThatThrownBy(() -> context.bindVariables(HttpJsonRequest.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("token");
  }

  @Test
  void credentialWithValidTokenDoesNotTripAuthValidation() {
    String variables =
        """
        {
          "method": "get",
          "authenticationConfiguration": {
            "authentication": { "type": "bearer", "token": "valid-token" },
            "url": "http://localhost:8086/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    var request = context.bindVariables(HttpJsonRequest.class);
    assertThat(request.getAuthentication()).isInstanceOf(BearerAuthentication.class);
  }

  /**
   * The inline URL wins over the credential's own, on any host: binding the credential and pointing
   * the task elsewhere are both the process author's decisions, so the override is deliberately
   * left unconstrained.
   */
  @Test
  void inlineUrlOverridesTheCredentialUrlEvenOnAnotherHost() {
    String variables =
        """
        {
          "method": "get",
          "url": "http://localhost:8086/other-path",
          "authenticationConfiguration": {
            "authentication": { "type": "bearer", "token": "valid-token" },
            "url": "http://127.0.0.1:9999/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThat(context.bindVariables(HttpJsonRequest.class).getUrl())
        .isEqualTo("http://localhost:8086/other-path");
  }

  @Test
  void malformedInlineUrlIsRejectedWhenCredentialIsBound() {
    String variables =
        """
        {
          "method": "get",
          "url": "not-a-url",
          "authenticationConfiguration": {
            "authentication": { "type": "bearer", "token": "valid-token" },
            "url": "http://localhost:8086/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThatThrownBy(() -> context.bindVariables(HttpJsonRequest.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Must be a http(s) URL");
  }

  /**
   * The URL may come from the credential instead of the model, so it is asserted on the effective
   * value ({@code isUrlPresent()}) rather than by a {@code @NotBlank} on the field - a model that
   * binds a credential and leaves the URL empty is exactly what Modeler sends when the required
   * inline field is hidden by the isEmpty condition.
   */
  @Test
  void credentialUrlSatisfiesTheUrlRequirementWithoutAnInlineUrl() {
    String variables =
        """
        {
          "method": "get",
          "authenticationConfiguration": {
            "authentication": { "type": "bearer", "token": "valid-token" },
            "url": "http://localhost:8086/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThat(context.bindVariables(HttpJsonRequest.class).getUrl())
        .isEqualTo("http://localhost:8086/http-endpoint");
  }

  /**
   * The blank case, distinct from the absent one above: Modeler may write an empty input when the
   * optional override is cleared, so a blank inline URL must fall back to the credential rather
   * than trip the shape check.
   */
  @Test
  void blankInlineUrlFallsBackToCredentialUrl() {
    String variables =
        """
        {
          "method": "get",
          "url": "",
          "authenticationConfiguration": {
            "authentication": { "type": "bearer", "token": "valid-token" },
            "url": "http://localhost:8086/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThat(context.bindVariables(HttpJsonRequest.class).getUrl())
        .isEqualTo("http://localhost:8086/http-endpoint");
  }

  @Test
  void neitherInlineNorCredentialUrlIsRejected() {
    String variables =
        """
        {
          "method": "get",
          "authenticationConfiguration": {
            "authentication": {
              "type": "oauth-client-credentials-flow",
              "oauthTokenEndpoint": "http://localhost:8086/token",
              "clientId": "id",
              "clientSecret": "secret",
              "clientAuthentication": "credentialsBody"
            }
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThatThrownBy(() -> context.bindVariables(HttpJsonRequest.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("No URL provided by the credential or the element template");
  }

  /**
   * "None" is excluded from the credential's dropdown by {@code excludeSubTypes}, so the editor
   * cannot produce this shape - the runtime check covers the hand-edited model.
   */
  @Test
  void credentialWithNoAuthenticationIsRejected() {
    String variables =
        """
        {
          "method": "get",
          "url": "http://localhost:8086/http-endpoint",
          "authenticationConfiguration": {
            "authentication": { "type": "noAuth" }
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThatThrownBy(() -> context.bindVariables(HttpJsonRequest.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("authentication mechanism other than 'None'");
  }

  @Test
  void credentialWithoutAnyAuthenticationIsRejected() {
    String variables =
        """
        {
          "method": "get",
          "url": "http://localhost:8086/http-endpoint",
          "authenticationConfiguration": {
            "url": "http://localhost:8086/http-endpoint"
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThatThrownBy(() -> context.bindVariables(HttpJsonRequest.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("authentication mechanism other than 'None'");
  }

  @Test
  void credentialWithoutUrlIsRejectedForAHostBoundAuthenticationType() {
    String variables =
        """
        {
          "method": "get",
          "url": "http://localhost:8086/http-endpoint",
          "authenticationConfiguration": {
            "authentication": { "type": "basic", "username": "u", "password": "p" }
          }
        }
        """;
    var context =
        OutboundConnectorContextBuilder.create()
            .includeAllValidators()
            .variables(variables)
            .build();

    assertThatThrownBy(() -> context.bindVariables(HttpJsonRequest.class))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("URL is required for this authentication type");
  }

  private HttpCommonResult arrange(String input) throws Exception {
    final var context =
        OutboundConnectorContextBuilder.create()
            .variables(input)
            .secrets(new StaticSecretProvider("foo"))
            .includeAllValidators()
            .build();
    return (HttpCommonResult) functionUnderTest.execute(context);
  }

  private record StaticSecretProvider(String secret) implements SecretProvider {

    @Override
    public String getSecret(String name, SecretContext context) {
      return secret;
    }
  }
}
