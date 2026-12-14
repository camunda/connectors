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
package io.camunda.connector.http.client.client.jdk.proxy;

import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import java.io.IOException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;

/**
 * Selects the connector HTTP proxy for a target, falling back to the JVM proxy settings:
 *
 * <ul>
 *   <li>host matching the non-proxy hosts: direct
 *   <li>connector proxy configured for the target's scheme: that proxy
 *   <li>otherwise: the JVM default {@link ProxySelector} ({@code -Dhttps.proxyHost}, …), so
 *       configuring a connector proxy for one scheme does not change the other
 * </ul>
 */
public class JvmFallbackProxySelector extends ProxySelector {

  private static final List<Proxy> NO_PROXY = List.of(Proxy.NO_PROXY);

  private final ProxyConfiguration proxyConfiguration;
  private final JdkProxySelector connectorSelector;

  public JvmFallbackProxySelector(ProxyConfiguration proxyConfiguration) {
    this.proxyConfiguration = proxyConfiguration;
    this.connectorSelector = new JdkProxySelector(proxyConfiguration);
  }

  @Override
  public List<Proxy> select(URI uri) {
    if (uri.getHost() != null && NonProxyHosts.isNonProxyHost(uri.getHost())) {
      return NO_PROXY;
    }
    if (proxyConfiguration.getProxyDetails(uri.getScheme()).isPresent()) {
      return connectorSelector.select(uri);
    }
    ProxySelector jvmDefault = ProxySelector.getDefault();
    return jvmDefault == null || jvmDefault == this ? NO_PROXY : jvmDefault.select(uri);
  }

  @Override
  public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
    connectorSelector.connectFailed(uri, sa, ioe);
  }
}
