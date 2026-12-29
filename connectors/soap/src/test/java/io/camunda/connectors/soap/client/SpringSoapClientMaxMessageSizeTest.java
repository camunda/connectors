/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connectors.soap.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connectors.soap.SoapConnectorInput.Authentication.None;
import io.camunda.connectors.soap.SoapConnectorInput.Version._1_1;
import io.camunda.connectors.soap.client.SpringSoapClient.WebServiceClient;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;

class SpringSoapClientMaxMessageSizeTest {

  private static final String ENVELOPE =
      "<env:Envelope xmlns:env=\"http://schemas.xmlsoap.org/soap/envelope/\"><env:Body>"
          + "<pong xmlns=\"urn:test\"/></env:Body></env:Envelope>";
  private static final byte[] RESPONSE = ENVELOPE.getBytes(StandardCharsets.UTF_8);

  private HttpServer server;
  private final AtomicReference<byte[]> responseBody = new AtomicReference<>(RESPONSE);
  private final AtomicReference<String> responseContentType = new AtomicReference<>("text/xml");

  @BeforeEach
  void startServer() throws Exception {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          byte[] body = responseBody.get();
          exchange.getResponseHeaders().add("Content-Type", responseContentType.get());
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void acceptsResponseOfExactlyTheLimit() throws Exception {
    assertThat(send(String.valueOf(RESPONSE.length))).contains("pong");
  }

  @Test
  void readsMultipartResponseWhoseBoundaryIsOnlyInTheContentTypeHeader() throws Exception {
    responseContentType.set(
        "multipart/related; type=\"text/xml\"; boundary=\"part\"; start=\"<root>\"");
    responseBody.set(
        ("--part\r\nContent-Type: text/xml; charset=UTF-8\r\nContent-ID: <root>\r\n\r\n"
                + ENVELOPE
                + "\r\n--part--\r\n")
            .getBytes(StandardCharsets.UTF_8));

    assertThat(send(null)).contains("pong");
  }

  @Test
  void rejectsResponseAboveTheLimitWithAnIncidentNamingIt() {
    assertThatThrownBy(() -> send(String.valueOf(RESPONSE.length - 1)))
        .isInstanceOf(ConnectorException.class)
        .hasMessage(
            "The SOAP response is larger than the maximum message size of "
                + (RESPONSE.length - 1)
                + " bytes. Set CAMUNDA_CONNECTOR_SOAP_MAX_MESSAGE_SIZE on the connector runtime"
                + " to change the limit.");
  }

  @Test
  void acceptsAnyResponseWhenTheLimitIsRemoved() throws Exception {
    assertThat(send("-1")).contains("pong");
  }

  @Test
  void defaultsToTenMegabytes() {
    assertThat(SpringSoapClient.parseMaxMessageSize(null)).isEqualTo(DataSize.ofBytes(10485760));
    assertThat(SpringSoapClient.parseMaxMessageSize(" ")).isEqualTo(DataSize.ofBytes(10485760));
  }

  @Test
  void parsesSizesWithUnits() {
    assertThat(SpringSoapClient.parseMaxMessageSize("20MB")).isEqualTo(DataSize.ofMegabytes(20));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "0MB", "ten", "10 MiB"})
  void rejectsInvalidSize(String value) {
    assertThatThrownBy(() -> SpringSoapClient.parseMaxMessageSize(value))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("CAMUNDA_CONNECTOR_SOAP_MAX_MESSAGE_SIZE");
  }

  private String send(String maxMessageSize) throws Exception {
    return new SpringSoapClient(WebServiceClient::new, maxMessageSize)
        .sendSoapRequest(
            "http://localhost:" + server.getAddress().getPort() + "/",
            new _1_1(null),
            null,
            "<ping xmlns=\"urn:test\"/>",
            new None(),
            5,
            Map.of());
  }
}
