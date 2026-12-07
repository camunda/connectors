/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.proxy;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * A WireMock HTTPS port backed by the self-signed certificate in {@code
 * wiremock-https/wiremock-https-keystore.p12} (the keystore of the AI Agent e2e tests), and the
 * trust of that same certificate for a client. The certificate is valid for {@code localhost} and
 * {@code 127.0.0.1}.
 */
public final class WireMockTls {

  private static final String KEYSTORE_RESOURCE = "/wiremock-https/wiremock-https-keystore.p12";
  private static final String KEYSTORE_PASSWORD = "changeit";
  private static final String KEYSTORE_TYPE = "PKCS12";

  private WireMockTls() {}

  /**
   * Returns an extension with a dynamic HTTP port and a dynamic HTTPS port with the certificate.
   */
  public static WireMockExtension extension() {
    return WireMockExtension.newInstance()
        .options(
            options()
                .dynamicPort()
                .dynamicHttpsPort()
                .keystorePath(keystoreFile().toString())
                .keystorePassword(KEYSTORE_PASSWORD)
                .keyManagerPassword(KEYSTORE_PASSWORD)
                .keystoreType(KEYSTORE_TYPE))
        .build();
  }

  /** Returns the trust manager that trusts only the certificate of the WireMock HTTPS port. */
  public static X509TrustManager trustManager() {
    try {
      final var trustManagerFactory =
          TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      trustManagerFactory.init(loadKeystore());
      return (X509TrustManager) trustManagerFactory.getTrustManagers()[0];
    } catch (GeneralSecurityException | IOException e) {
      throw new IllegalStateException("Cannot trust the certificate of " + KEYSTORE_RESOURCE, e);
    }
  }

  /** Returns the TLS context of a client that trusts the certificate of the WireMock HTTPS port. */
  public static SSLContext sslContext(X509TrustManager trustManager) {
    try {
      final var sslContext = SSLContext.getInstance("TLS");
      sslContext.init(null, new X509TrustManager[] {trustManager}, null);
      return sslContext;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Cannot create the TLS context of the client", e);
    }
  }

  private static KeyStore loadKeystore() throws GeneralSecurityException, IOException {
    final var keyStore = KeyStore.getInstance(KEYSTORE_TYPE);
    try (InputStream in = WireMockTls.class.getResourceAsStream(KEYSTORE_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Missing test resource " + KEYSTORE_RESOURCE);
      }
      keyStore.load(in, KEYSTORE_PASSWORD.toCharArray());
    }
    return keyStore;
  }

  private static Path keystoreFile() {
    final var resource = WireMockTls.class.getResource(KEYSTORE_RESOURCE);
    if (resource == null) {
      throw new IllegalStateException("Missing test resource " + KEYSTORE_RESOURCE);
    }
    try {
      return Path.of(resource.toURI());
    } catch (URISyntaxException e) {
      throw new IllegalStateException("Invalid URI for test resource " + KEYSTORE_RESOURCE, e);
    }
  }
}
