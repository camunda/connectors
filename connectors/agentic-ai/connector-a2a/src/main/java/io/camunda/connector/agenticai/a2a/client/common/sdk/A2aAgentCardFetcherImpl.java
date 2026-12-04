/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED;
import static org.apache.commons.lang3.StringUtils.isBlank;

import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aCardHostGuard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.api.error.ConnectorException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.Map;
import org.a2aproject.sdk.A2A;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.spec.A2AClientError;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.a2aproject.sdk.spec.AgentCard;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class A2aAgentCardFetcherImpl implements A2aAgentCardFetcher {

  private static final Logger LOGGER = LoggerFactory.getLogger(A2aAgentCardFetcherImpl.class);
  private static final String DEFAULT_AGENT_CARD_PATH = ".well-known/agent-card.json";

  // The SDK adds this header to its own transport calls but not to the agent card request.
  static final String A2A_VERSION_HEADER = "A2A-Version";
  static final String A2A_VERSION = "1.0";

  private final A2AHttpClient httpClient;
  private final A2aAuthenticationHeadersResolver authenticationHeadersResolver;

  public A2aAgentCardFetcherImpl(
      A2aHttpClientFactory httpClientFactory,
      A2aAuthenticationHeadersResolver authenticationHeadersResolver) {
    this.httpClient = httpClientFactory.createHttpClient();
    this.authenticationHeadersResolver = authenticationHeadersResolver;
  }

  @Override
  public A2aAgentCard fetchAgentCard(
      A2aConnectionConfiguration connection, A2aAuthentication authentication) {
    LOGGER.debug("Fetching agent-card from URL: {}", connection.url());
    AgentCard agentCard = fetchSdkAgentCard(connection, authentication);
    return convertAgentCard(agentCard);
  }

  @Override
  public A2aSdkAgentCard fetchAgentCardRaw(
      A2aConnectionConfiguration connection, A2aAuthentication authentication) {
    return new A2aSdkAgentCard(fetchSdkAgentCard(connection, authentication));
  }

  private AgentCard fetchSdkAgentCard(
      A2aConnectionConfiguration connection, A2aAuthentication authentication) {
    final var relativeCardPath = relativeCardPath(connection.agentCardLocation());
    final Map<String, String> headers =
        new HashMap<>(authenticationHeadersResolver.resolveHeaders(authentication));
    headers.put(A2A_VERSION_HEADER, A2A_VERSION);
    final AgentCard card;
    try {
      card = A2A.getAgentCard(httpClient, connection.url(), relativeCardPath, headers);
    } catch (A2AClientError e) {
      throw A2aAuthenticationRejection.find(e)
          .map(rejection -> rejection.toAgentCardException(e))
          .orElseGet(() -> agentCardRetrievalFailed(relativeCardPath, e));
    }
    // No request goes to an interface of the card before this check passes.
    A2aCardHostGuard.verify(card, connection.url(), connection.additionalTrustedHosts());
    return card;
  }

  /**
   * The card location is a path relative to the server URL. A location with a scheme or a host lets
   * the SDK drop the host of the connection, so it fails here.
   */
  private static String relativeCardPath(@Nullable String location) {
    if (isBlank(location)) {
      return DEFAULT_AGENT_CARD_PATH;
    }
    try {
      final var uri = new URI(location);
      if (!uri.isAbsolute() && uri.getRawAuthority() == null) {
        return location;
      }
    } catch (URISyntaxException e) {
      // a location that is not a URI reference fails below
    }
    throw new ConnectorException(
        ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED,
        "The 'Agent card location' must be a path relative to the A2A server URL. Remove the scheme and the host from it.");
  }

  /** The text names the HTTP status and never the response body or the target of a redirect. */
  private static ConnectorException agentCardRetrievalFailed(
      String relativeCardPath, A2AClientError error) {
    final var redirect =
        ExceptionUtils.getThrowableList(error).stream()
            .filter(A2AClientHTTPError.class::isInstance)
            .map(A2AClientHTTPError.class::cast)
            .filter(httpError -> httpError.getCode() >= 300 && httpError.getCode() < 400)
            .findFirst();
    if (redirect.isPresent()) {
      return new ConnectorException(
          ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED,
          ("The agent card request got HTTP %d. The client follows no redirect."
                  + " Use the final address as the A2A server URL.")
              .formatted(redirect.get().getCode()),
          error);
    }
    return new ConnectorException(
        ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED,
        "Failed to load agent card from %s".formatted(relativeCardPath),
        error);
  }

  private A2aAgentCard convertAgentCard(AgentCard agentCard) {
    final var agentSkills =
        agentCard.skills().stream()
            .map(skill ->
                A2aAgentCard.AgentSkill.builder()
                    .id(skill.id())
                    .name(skill.name())
                    .description(skill.description())
                    .tags(skill.tags())
                    .examples(skill.examples())
                    .inputModes(
                        CollectionUtils.isEmpty(skill.inputModes())
                            ? agentCard.defaultInputModes()
                            : skill.inputModes())
                    .outputModes(
                        CollectionUtils.isEmpty(skill.outputModes())
                            ? agentCard.defaultOutputModes()
                            : skill.outputModes())
                    .build())
            .toList();
    return new A2aAgentCard(agentCard.name(), agentCard.description(), agentSkills);
  }
}
