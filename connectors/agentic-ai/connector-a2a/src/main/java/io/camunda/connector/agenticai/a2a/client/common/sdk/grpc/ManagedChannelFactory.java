/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.grpc;

import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.grpc.HttpConnectProxiedSocketAddress;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/**
 * Factory that creates and tracks gRPC channels, providing cleanup functionality. The channels
 * connect through the HTTP proxy configured for the scheme of the channel (https with TLS, http
 * without), unless the target host is a non-proxy host.
 */
public class ManagedChannelFactory implements AutoCloseable {
  private final boolean useTls;
  private final AgenticAiHttpProxySupport proxySupport;
  private final List<ManagedChannel> createdChannels;

  public ManagedChannelFactory(boolean useTls, AgenticAiHttpProxySupport proxySupport) {
    this.useTls = useTls;
    this.proxySupport = proxySupport;
    this.createdChannels = new ArrayList<>();
  }

  /**
   * Create a new channel and track it for cleanup.
   *
   * @param target the target address for the channel
   * @return the created channel
   */
  public ManagedChannel create(String target) {
    var builder = ManagedChannelBuilder.forTarget(target).proxyDetector(this::detectProxy);
    if (useTls) {
      builder = builder.useTransportSecurity();
    } else {
      builder = builder.usePlaintext();
    }
    ManagedChannel channel = builder.build();
    createdChannels.add(channel);
    return channel;
  }

  private @Nullable HttpConnectProxiedSocketAddress detectProxy(SocketAddress targetAddress) {
    if (!(targetAddress instanceof InetSocketAddress target)
        || NonProxyHosts.isNonProxyHost(target.getHostString())) {
      return null;
    }

    final var scheme = useTls ? ProxyConfiguration.SCHEME_HTTPS : ProxyConfiguration.SCHEME_HTTP;
    return proxySupport
        .getProxyConfiguration()
        .getProxyDetails(scheme)
        .map(proxy ->
            HttpConnectProxiedSocketAddress.newBuilder()
                .setProxyAddress(new InetSocketAddress(proxy.host(), proxy.port()))
                .setTargetAddress(target)
                .setUsername(proxy.hasCredentials() ? proxy.user() : null)
                .setPassword(proxy.hasCredentials() ? proxy.password() : null)
                .build())
        .orElse(null);
  }

  @Override
  public void close() {
    // Initiate shutdown on all channels first (non-blocking)
    for (ManagedChannel channel : createdChannels) {
      try {
        channel.shutdown();
      } catch (Exception ignored) {
        // best-effort cleanup
      }
    }

    // Give all channels a total of 5 seconds to terminate gracefully
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    for (ManagedChannel channel : createdChannels) {
      try {
        long remaining = deadline - System.nanoTime();
        if (remaining > 0 && !channel.awaitTermination(remaining, TimeUnit.NANOSECONDS)) {
          channel.shutdownNow();
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        channel.shutdownNow();
      } catch (Exception ignored) {
        // best-effort cleanup
      }
    }

    // Give channels that needed force shutdown another 2 seconds total
    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    for (ManagedChannel channel : createdChannels) {
      try {
        if (!channel.isTerminated()) {
          long remaining = deadline - System.nanoTime();
          if (remaining > 0) {
            channel.awaitTermination(remaining, TimeUnit.NANOSECONDS);
          }
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        // Continue with remaining channels despite interruption
      } catch (Exception ignored) {
        // best-effort cleanup
      }
    }

    createdChannels.clear();
  }
}
