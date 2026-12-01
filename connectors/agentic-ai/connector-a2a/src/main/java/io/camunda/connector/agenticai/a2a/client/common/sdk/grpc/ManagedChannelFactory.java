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
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.grpc.HttpConnectProxiedSocketAddress;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.io.IOException;
import java.net.InetAddress;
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
   * Create a new channel and track it for cleanup. When a proxy is configured for the scheme of the
   * channel, the channel connects through it, with its credentials, unless the target host is a
   * non-proxy host. The proxy host is resolved when the channel connects, and an unresolvable host
   * fails the connection attempt. Without a configured proxy, the channel keeps the default proxy
   * detection of gRPC.
   *
   * @param target the target address for the channel
   * @return the created channel
   */
  public ManagedChannel create(String target) {
    var builder = ManagedChannelBuilder.forTarget(target);
    final var scheme = useTls ? ProxyConfiguration.SCHEME_HTTPS : ProxyConfiguration.SCHEME_HTTP;
    final var proxy = proxySupport.getProxyConfiguration().getProxyDetails(scheme);
    if (proxy.isPresent()) {
      final var details = proxy.get();
      builder = builder.proxyDetector(targetAddress -> detectProxy(targetAddress, details));
    }
    if (useTls) {
      builder = builder.useTransportSecurity();
    } else {
      builder = builder.usePlaintext();
    }
    ManagedChannel channel = builder.build();
    createdChannels.add(channel);
    return channel;
  }

  private static @Nullable HttpConnectProxiedSocketAddress detectProxy(
      SocketAddress targetAddress, ProxyDetails proxy) throws IOException {
    if (!(targetAddress instanceof InetSocketAddress target)
        || NonProxyHosts.isNonProxyHost(target.getHostString())) {
      return null;
    }

    return HttpConnectProxiedSocketAddress.newBuilder()
        .setProxyAddress(new InetSocketAddress(InetAddress.getByName(proxy.host()), proxy.port()))
        .setTargetAddress(target)
        .setUsername(proxy.hasCredentials() ? proxy.user() : null)
        .setPassword(proxy.hasCredentials() ? proxy.password() : null)
        .build();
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
