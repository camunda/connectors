/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

import io.camunda.connector.agenticai.a2a.client.common.A2aAgentCardFetcher;
import io.camunda.connector.agenticai.a2a.client.common.model.A2aConnectionConfiguration;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.A2aAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.auth.NoAuthentication;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.sdk.auth.A2aAuthenticationHeadersResolver;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.api.error.ConnectorException;
import java.util.HashMap;
import java.util.Map;
import org.a2aproject.sdk.A2A;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.spec.A2AClientError;
import org.a2aproject.sdk.spec.AgentCard;
import org.apache.commons.collections4.CollectionUtils;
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
    AgentCard agentCard = fetchSdkAgentCard(connection, authentication, true);
    return convertAgentCard(agentCard);
  }

  @Override
  public A2aSdkAgentCard fetchAgentCardRaw(
      A2aConnectionConfiguration connection, A2aAuthentication authentication) {
    return new A2aSdkAgentCard(fetchSdkAgentCard(connection, authentication, true));
  }

  @Override
  public A2aSdkAgentCard fetchAgentCardForPolling(A2aConnectionConfiguration connection) {
    return new A2aSdkAgentCard(fetchSdkAgentCard(connection, new NoAuthentication(), false));
  }

  private AgentCard fetchSdkAgentCard(
      A2aConnectionConfiguration connection,
      A2aAuthentication authentication,
      boolean includeAuthenticationHints) {
    final var relativeCardPath =
        isNotBlank(connection.agentCardLocation())
            ? connection.agentCardLocation()
            : DEFAULT_AGENT_CARD_PATH;
    final Map<String, String> headers =
        new HashMap<>(authenticationHeadersResolver.resolveHeaders(authentication));
    headers.put(A2A_VERSION_HEADER, A2A_VERSION);
    try {
      return A2A.getAgentCard(httpClient, connection.url(), relativeCardPath, headers);
    } catch (A2AClientError e) {
      if (includeAuthenticationHints) {
        final var rejection = A2aAuthenticationRejection.find(e);
        if (rejection.isPresent()) {
          throw rejection.get().toAgentCardException(e);
        }
      }
      throw new ConnectorException(
          ERROR_CODE_A2A_CLIENT_AGENT_CARD_RETRIEVAL_FAILED,
          "Failed to load agent card from %s".formatted(relativeCardPath),
          e);
    }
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
