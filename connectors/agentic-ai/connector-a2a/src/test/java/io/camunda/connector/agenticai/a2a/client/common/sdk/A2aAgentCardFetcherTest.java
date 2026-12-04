/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */

package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyMap;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.BearerAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import java.util.List;
import java.util.Map;
import org.a2aproject.sdk.A2A;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.spec.A2AClientError;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

class A2aAgentCardFetcherTest {

  public static final String AGENT_URL = "https://a2a.example.com";
  public static final List<String> DEFAULT_INPUT_MODES = List.of("text");
  public static final List<String> DEFAULT_OUTPUT_MODES = List.of("application/json");
  private static final Map<String, String> VERSION_HEADER = Map.of("A2A-Version", "1.0");

  private final A2AHttpClient mockHttpClient = mock(A2AHttpClient.class);
  private final OAuthClientCredentialsTokenResolver tokenResolver =
      mock(OAuthClientCredentialsTokenResolver.class);
  private final A2aAgentCardFetcher agentCardFetcher =
      new A2aAgentCardFetcherImpl(
          mockHttpClientFactory(), new A2aAuthenticationHeadersResolver(tokenResolver));

  private A2aHttpClientFactory mockHttpClientFactory() {
    A2aHttpClientFactory factory = mock(A2aHttpClientFactory.class);
    when(factory.createHttpClient()).thenReturn(mockHttpClient);
    return factory;
  }

  @Test
  void fetchAgentCardWithCustomLocation() {
    final var location = "abc/agent.json";
    final var request = buildConfiguration(location);
    final var agentCard = createAgentCard(null, null);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(agentCard);

      final var result = agentCardFetcher.fetchAgentCard(request, new NoAuthentication());

      a2aStatic.verify(() -> A2A.getAgentCard(mockHttpClient, AGENT_URL, location, VERSION_HEADER));
      assertAgentCard(result, DEFAULT_INPUT_MODES, DEFAULT_OUTPUT_MODES);
    }
  }

  @ParameterizedTest
  @NullAndEmptySource
  void fetchAgentCardWithoutCustomLocation(String agentCardLocation) {
    final var request = buildConfiguration(agentCardLocation);
    final var agentCard = createAgentCard(null, null);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(agentCard);

      final var result = agentCardFetcher.fetchAgentCard(request, new NoAuthentication());

      a2aStatic.verify(() ->
          A2A.getAgentCard(
              mockHttpClient, AGENT_URL, ".well-known/agent-card.json", VERSION_HEADER));
      assertAgentCard(result, DEFAULT_INPUT_MODES, DEFAULT_OUTPUT_MODES);
    }
  }

  @Test
  void fetchAgentCardWithSkillsInputAndOutputMode() {
    List<String> inputModes = List.of("text", "application/json");
    List<String> outputModes = List.of("image/jpeg");
    final var request = buildConfiguration(castToNonNull(null));
    final var agentCard = createAgentCard(inputModes, outputModes);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(agentCard);

      final var result = agentCardFetcher.fetchAgentCard(request, new NoAuthentication());

      a2aStatic.verify(() ->
          A2A.getAgentCard(
              mockHttpClient, AGENT_URL, ".well-known/agent-card.json", VERSION_HEADER));
      assertAgentCard(result, inputModes, outputModes);
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://evil.example.net/agent.json",
        "//evil.example.net/agent.json",
        "http:evil.example.net/agent.json",
        "mailto:a@evil.example.net",
        "\\\\evil.example.net\\agent.json"
      })
  void rejectsAnAgentCardLocationWithASchemeOrAHostBeforeAnyRequest(String location) {
    final var request = buildConfiguration(location);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      assertThatThrownBy(() -> agentCardFetcher.fetchAgentCard(request, new NoAuthentication()))
          .isInstanceOf(ConnectorException.class)
          .hasMessageContaining("Agent card location")
          .hasMessageContaining("relative");

      a2aStatic.verifyNoInteractions();
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/agent.json",
        "cards/agent.json?tenant=a",
        "../agent.json",
        "evil.example.net/agent.json"
      })
  void acceptsAnAgentCardLocationThatIsAPathRelativeToTheServerUrl(String location) {
    final var request = buildConfiguration(location);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(createAgentCard(null, null));

      agentCardFetcher.fetchAgentCard(request, new NoAuthentication());

      a2aStatic.verify(() -> A2A.getAgentCard(mockHttpClient, AGENT_URL, location, VERSION_HEADER));
    }
  }

  @Test
  void failsWhenTheCardDeclaresAnInterfaceOnAnUntrustedHost() {
    final var request = buildConfiguration(castToNonNull(null));
    final var card =
        cardWithInterface(new AgentInterface("JSONRPC", "https://evil.example.net/a2a"));

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(card);

      assertThatThrownBy(() -> agentCardFetcher.fetchAgentCardRaw(request, new NoAuthentication()))
          .isInstanceOfSatisfying(
              ConnectorException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo("A2A_CLIENT_UNTRUSTED_INTERFACE_ORIGIN"));
    }
  }

  @Test
  void acceptsAnInterfaceOnATrustedHost() {
    final var request =
        new A2aConnectionConfiguration(AGENT_URL, castToNonNull(null), List.of("grpc.example.com"));
    final var card = cardWithInterface(new AgentInterface("GRPC", "grpc.example.com:443"));

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(card);

      assertThat(agentCardFetcher.fetchAgentCardRaw(request, new NoAuthentication())).isNotNull();
    }
  }

  @Test
  void namesTheStatusAndNoTargetWhenTheAgentCardRequestGetsARedirect() {
    final var request = buildConfiguration(castToNonNull(null));
    final var redirect =
        new A2AClientHTTPError(
            302,
            "Failed to obtain agent card: 302",
            "",
            Map.of("Location", List.of("http://169.254.169.254/latest")));

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenThrow(redirect);

      assertThatThrownBy(() -> agentCardFetcher.fetchAgentCard(request, new NoAuthentication()))
          .isInstanceOf(ConnectorException.class)
          .hasMessageContaining("HTTP 302")
          .hasMessageContaining("follows no redirect")
          .hasMessageNotContaining("169.254.169.254");
    }
  }

  @Test
  void putsNoResponseBodyIntoTheTextOfAFailedAgentCardRequest() {
    final var request = buildConfiguration(castToNonNull(null));
    final var failure =
        new A2AClientHTTPError(
            500, "Failed to obtain agent card: 500", "internal-service-secret-body", Map.of());

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenThrow(failure);

      assertThatThrownBy(() -> agentCardFetcher.fetchAgentCard(request, new NoAuthentication()))
          .isInstanceOf(ConnectorException.class)
          .hasMessageNotContaining("internal-service-secret-body");
    }
  }

  private AgentCard cardWithInterface(AgentInterface agentInterface) {
    return AgentCard.builder()
        .name("Travel agent")
        .description("Helps with travel bookings")
        .version("1.0.0")
        .capabilities(AgentCapabilities.builder().build())
        .defaultInputModes(DEFAULT_INPUT_MODES)
        .defaultOutputModes(DEFAULT_OUTPUT_MODES)
        .skills(List.of())
        .supportedInterfaces(List.of(agentInterface))
        .build();
  }

  private A2aConnectionConfiguration buildConfiguration(String agentCardLocation) {
    return new A2aConnectionConfiguration(AGENT_URL, agentCardLocation);
  }

  private AgentCard createAgentCard(
      @Nullable List<String> skillInputModes, @Nullable List<String> skillOutputModes) {
    return AgentCard.builder()
        .name("Travel agent")
        .description("Helps with travel bookings")
        .version("1.0.0")
        .documentationUrl("http://example.com/docs")
        .capabilities(AgentCapabilities.builder().streaming(true).pushNotifications(true).build())
        .defaultInputModes(DEFAULT_INPUT_MODES)
        .defaultOutputModes(DEFAULT_OUTPUT_MODES)
        .skills(
            List.of(
                AgentSkill.builder()
                    .id("hotel-booking")
                    .name("Hotel Booking")
                    .description("Book a hotel room")
                    .tags(List.of("booking", "hotel"))
                    .examples(List.of("Book a single room", "Book a double room"))
                    .inputModes(skillInputModes != null ? skillInputModes : List.of())
                    .outputModes(skillOutputModes != null ? skillOutputModes : List.of())
                    .build()))
        .supportedInterfaces(
            List.of(new AgentInterface(TransportProtocol.JSONRPC.asString(), AGENT_URL + "/a2a")))
        .build();
  }

  @Test
  void fetchAgentCardRawWrapsTheSdkCardInTheAdapterHandle() {
    final var agentCard = createAgentCard(null, null);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(agentCard);

      final var result =
          agentCardFetcher.fetchAgentCardRaw(
              buildConfiguration(castToNonNull(null)), new NoAuthentication());

      assertThat(result.sdkAgentCard()).isSameAs(agentCard);
      assertThat(result.name()).isEqualTo("Travel agent");
      a2aStatic.verify(() ->
          A2A.getAgentCard(
              mockHttpClient, AGENT_URL, ".well-known/agent-card.json", VERSION_HEADER));
    }
  }

  @Test
  void shouldWrapA2aClientErrorInConnectorException() {
    final var location = "invalid/path.json";
    final var request = buildConfiguration(location);
    final var expectedException = new A2AClientError("Agent card not found");

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenThrow(expectedException);

      assertThatThrownBy(() -> agentCardFetcher.fetchAgentCard(request, new NoAuthentication()))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue(
              "errorCode", "ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED")
          .hasMessageContaining("Failed to load agent card from " + location)
          .hasCause(expectedException);
    }
  }

  @ParameterizedTest
  @NullAndEmptySource
  void shouldIncludeDefaultPathInErrorMessageWhenLocationIsNullOrEmpty(String agentCardLocation) {
    final var request = buildConfiguration(agentCardLocation);
    final var expectedException = new A2AClientError("Agent card not found");

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenThrow(expectedException);

      assertThatThrownBy(() -> agentCardFetcher.fetchAgentCard(request, new NoAuthentication()))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue(
              "errorCode", "ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED")
          .hasMessageContaining("Failed to load agent card from .well-known/agent-card.json")
          .hasCause(expectedException);
    }
  }

  @Test
  void sendsTheAuthenticationHeadersWithTheAgentCardRequest() {
    final var agentCard = createAgentCard(null, null);

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenReturn(agentCard);

      agentCardFetcher.fetchAgentCard(
          buildConfiguration(castToNonNull(null)), new BearerAuthentication("card-token"));

      a2aStatic.verify(() ->
          A2A.getAgentCard(
              mockHttpClient,
              AGENT_URL,
              ".well-known/agent-card.json",
              Map.of("A2A-Version", "1.0", "Authorization", "Bearer card-token")));
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403})
  void translatesARejectedAgentCardRequestIntoAnAuthenticationError(int status) {
    final var rejection = new A2AClientHTTPError(status, "rejected", null, Map.of());

    try (MockedStatic<A2A> a2aStatic = mockStatic(A2A.class)) {
      a2aStatic
          .when(() -> A2A.getAgentCard(any(A2AHttpClient.class), anyString(), any(), anyMap()))
          .thenThrow(rejection);

      assertThatThrownBy(() ->
              agentCardFetcher.fetchAgentCard(
                  buildConfiguration(castToNonNull(null)), new NoAuthentication()))
          .isInstanceOf(ConnectorException.class)
          .hasFieldOrPropertyWithValue("errorCode", "A2A_CLIENT_AUTHENTICATION_FAILED")
          .hasMessage(
              "The remote agent rejected the Agent Card request (HTTP %d). The security schemes of"
                      .formatted(status)
                  + " the agent are unknown. Check the fields 'Authentication' and 'Authenticate"
                  + " Agent Card request'.")
          .hasCause(rejection);
    }
  }

  private void assertAgentCard(
      A2aAgentCard agentCardResult, List<String> inputModes, List<String> outputModes) {
    assertThat(agentCardResult.name()).isEqualTo("Travel agent");
    assertThat(agentCardResult.description()).isEqualTo("Helps with travel bookings");
    assertThat(agentCardResult.skills())
        .containsExactly(
            A2aAgentCard.AgentSkill.builder()
                .id("hotel-booking")
                .name("Hotel Booking")
                .description("Book a hotel room")
                .tags(List.of("booking", "hotel"))
                .examples(List.of("Book a single room", "Book a double room"))
                .inputModes(inputModes)
                .outputModes(outputModes)
                .build());
  }
}
