/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.auth;

import static io.camunda.connector.agenticai.a2a.client.common.A2aErrorCodes.ERROR_CODE_A2A_CLIENT_UNTRUSTED_INTERFACE_ORIGIN;

import io.camunda.connector.api.error.ConnectorException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.jspecify.annotations.Nullable;

/**
 * The interface URLs come from the agent card. A compromised card could send credentials to a
 * foreign host, so every interface must point to the host of the configured server URL or to a
 * trusted host.
 *
 * <p>The guard compares host names and not ports, because the gRPC interface of an agent commonly
 * listens on another port than its HTTP interfaces.
 */
public final class A2aCardHostGuard {

  private A2aCardHostGuard() {}

  public static void verify(
      AgentCard card, String serverUrl, @Nullable List<String> additionalTrustedHosts) {
    final Set<String> trusted =
        additionalTrustedHosts == null
            ? Set.of()
            : additionalTrustedHosts.stream()
                .map(A2aCardHostGuard::normalize)
                .collect(Collectors.toSet());
    final var serverHost = hostOf(serverUrl);

    for (AgentInterface agentInterface : card.supportedInterfaces()) {
      final var interfaceHost = hostOf(agentInterface.url());
      if (!interfaceHost.equals(serverHost) && !trusted.contains(interfaceHost)) {
        throw new ConnectorException(
            ERROR_CODE_A2A_CLIENT_UNTRUSTED_INTERFACE_ORIGIN,
            ("The agent card declares an interface at host '%s' (%s), which differs from the host '%s' of the A2A server URL."
                    + " The client makes no request to this host."
                    + " To trust the host, add it to 'Additional trusted hosts'.")
                .formatted(interfaceHost, agentInterface.protocolBinding(), serverHost));
      }
    }
  }

  private static String hostOf(String url) {
    final var host = parse(url).getHost();
    if (host == null) {
      throw new ConnectorException(
          ERROR_CODE_A2A_CLIENT_UNTRUSTED_INTERFACE_ORIGIN,
          "The URL '%s' has no host, so the client cannot check where to send credentials."
              .formatted(url));
    }
    return normalize(host);
  }

  /**
   * A gRPC target such as {@code host:443} is not a URL with a host, so it gets a scheme for
   * parsing.
   */
  private static URI parse(String url) {
    try {
      final var uri = new URI(url);
      if (uri.getHost() != null) {
        return uri;
      }
    } catch (URISyntaxException e) {
      // a target such as 127.0.0.1:443 is not a URI, so it is parsed with a scheme below
    }
    try {
      return new URI("dns://" + url);
    } catch (URISyntaxException e) {
      throw new ConnectorException(
          ERROR_CODE_A2A_CLIENT_UNTRUSTED_INTERFACE_ORIGIN,
          "The URL '%s' is not valid, so the client cannot check where to send credentials."
              .formatted(url));
    }
  }

  private static String normalize(String host) {
    return host.trim().toLowerCase(Locale.ROOT);
  }
}
