/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import static io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelTimeouts.deriveTimeoutSetting;

import com.anthropic.bedrock.backends.BedrockMantleBackend;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.ClientOptions;
import com.anthropic.core.RequestOptions;
import com.anthropic.core.http.HttpClient;
import com.anthropic.core.http.HttpRequest;
import com.anthropic.core.http.HttpResponse;
import com.anthropic.core.http.Interceptor;
import com.anthropic.foundry.backends.FoundryBackend;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModel;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.FoundryCredentialResolver;
import io.camunda.connector.agenticai.aiagent.configuration.AgenticAiConnectorsConfigurationProperties.ChatModelProperties;
import io.camunda.connector.agenticai.aiagent.model.chatmodel.ChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicApiBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicAwsBedrockMantleBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicCustomBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicChatModelConfiguration.AnthropicBackend.AnthropicFoundryBackend;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.ApiKeyAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.AnthropicCustomEndpointAuthentication.NoAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.AwsAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.FoundryAuthentication;
import io.camunda.connector.agenticai.aiagent.request.v2.OAuthClientCredentialsAuthentication;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.http.client.authentication.OAuthClientCredentialsTokenResolver;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;

public class AnthropicChatModelFactory implements ChatModelFactory {

  private static final Logger LOGGER = LoggerFactory.getLogger(AnthropicChatModelFactory.class);

  private final ChatModelProperties config;
  private final AgenticAiHttpProxySupport httpProxySupport;
  private final AnthropicMessageRequestConverter requestConverter;
  private final AnthropicMessageResponseConverter responseConverter;
  private final OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver;
  private final FoundryCredentialResolver foundryCredentialResolver;

  public AnthropicChatModelFactory(
      ChatModelProperties config,
      AgenticAiHttpProxySupport httpProxySupport,
      AnthropicMessageRequestConverter requestConverter,
      AnthropicMessageResponseConverter responseConverter,
      OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver,
      FoundryCredentialResolver foundryCredentialResolver) {
    this.config = config;
    this.httpProxySupport = httpProxySupport;
    this.requestConverter = requestConverter;
    this.responseConverter = responseConverter;
    this.oAuthClientCredentialsTokenResolver = oAuthClientCredentialsTokenResolver;
    this.foundryCredentialResolver = foundryCredentialResolver;
  }

  @Override
  public boolean supports(ChatModelConfiguration configuration) {
    return configuration instanceof AnthropicChatModelConfiguration;
  }

  @Override
  public ChatModel create(ChatModelConfiguration configuration) {
    final var model = (AnthropicChatModelConfiguration) configuration;
    final var connection = model.anthropic();
    final var timeout =
        deriveTimeoutSetting("Anthropic model call", config, connection.timeouts(), LOGGER);

    final var client =
        buildClient(
            connection.backend(),
            timeout,
            httpProxySupport,
            oAuthClientCredentialsTokenResolver,
            foundryCredentialResolver);
    return new AnthropicChatModel(client, model, requestConverter, responseConverter);
  }

  private static AnthropicClient buildClient(
      AnthropicBackend backend,
      Duration timeout,
      AgenticAiHttpProxySupport httpProxySupport,
      OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver,
      FoundryCredentialResolver foundryCredentialResolver) {
    final var builder = AnthropicOkHttpClient.builder();

    final URI targetEndpoint =
        switch (backend) {
          case AnthropicApiBackend apiBackend -> applyApiBackend(builder, apiBackend);
          case AnthropicAwsBedrockMantleBackend awsBedrockMantleBackend ->
              applyAwsBedrockMantleBackend(builder, awsBedrockMantleBackend);
          case AnthropicFoundryBackend foundryBackend ->
              applyFoundryBackend(builder, foundryBackend, foundryCredentialResolver, timeout);
          case AnthropicCustomBackend custom ->
              applyCustomBackend(builder, custom, oAuthClientCredentialsTokenResolver);
        };

    builder.timeout(timeout);
    builder.addInterceptor(noRedirects());

    httpProxySupport
        .okHttpProxy(targetEndpoint)
        .ifPresent(p -> {
          builder.proxy(p.proxy());
          if (p.hasCredentials()) {
            builder.proxyAuthenticator(new AnthropicProxyAuthenticator(p));
          }
        });
    return builder.build();
  }

  /**
   * Turns off redirects in the request options of each request. The Anthropic client has no
   * client-level redirect option.
   */
  private static Interceptor noRedirects() {
    return httpClient ->
        new HttpClient() {
          @Override
          public HttpResponse execute(HttpRequest request, RequestOptions requestOptions) {
            return httpClient.execute(request, withoutRedirects(requestOptions));
          }

          @Override
          public CompletableFuture<HttpResponse> executeAsync(
              HttpRequest request, RequestOptions requestOptions) {
            return httpClient.executeAsync(request, withoutRedirects(requestOptions));
          }

          @Override
          public void close() {
            httpClient.close();
          }
        };
  }

  private static RequestOptions withoutRedirects(RequestOptions requestOptions) {
    return requestOptions.toBuilder().followRedirects(false).build();
  }

  /**
   * Returns the endpoint that the client connects to: the configured endpoint, or the production
   * Anthropic API of the SDK when it is unset.
   */
  private static URI applyApiBackend(
      AnthropicOkHttpClient.Builder builder, AnthropicApiBackend apiBackend) {
    builder.apiKey(apiBackend.anthropic().apiKey());

    if (apiBackend.anthropic().endpoint() != null) {
      builder.baseUrl(apiBackend.anthropic().endpoint());
    }
    return URI.create(
        Objects.requireNonNullElse(
            apiBackend.anthropic().endpoint(), ClientOptions.PRODUCTION_URL));
  }

  /** Returns the configured endpoint, which the client connects to. */
  private static URI applyCustomBackend(
      AnthropicOkHttpClient.Builder builder,
      AnthropicCustomBackend custom,
      OAuthClientCredentialsTokenResolver oAuthClientCredentialsTokenResolver) {
    builder.baseUrl(custom.custom().endpoint());

    switch (custom.custom().authentication()) {
      case ApiKeyAuthentication apiKeyAuth -> builder.apiKey(apiKeyAuth.apiKey());
      case NoAuthentication ignored -> {}
      case OAuthClientCredentialsAuthentication oauth ->
          builder.addInterceptor(
              OAuthBearerTokenInterceptor.create(
                  oAuthClientCredentialsTokenResolver,
                  oauth.oauthTokenEndpoint(),
                  oauth.clientId(),
                  oauth.clientSecret(),
                  oauth.audience(),
                  oauth.clientAuthentication().oauthConstant(),
                  oauth.scopes()));
    }
    return URI.create(custom.custom().endpoint());
  }

  /** Returns the base URL of the built SDK backend, which the client connects to. */
  private static URI applyAwsBedrockMantleBackend(
      AnthropicOkHttpClient.Builder builder,
      AnthropicAwsBedrockMantleBackend awsBedrockMantleBackend) {
    final var awsBedrockMantle = awsBedrockMantleBackend.awsBedrockMantle();
    final var backendBuilder =
        BedrockMantleBackend.builder().region(Region.of(awsBedrockMantle.region()));

    if (awsBedrockMantle.endpoint() != null) {
      // passed through verbatim: BedrockMantleBackend.baseUrl() otherwise defaults to
      // https://bedrock-mantle.<region>.api.aws/anthropic, so an override must include the
      // /anthropic path segment itself (documented on the endpoint field).
      backendBuilder.baseUrl(awsBedrockMantle.endpoint());
    }

    switch (awsBedrockMantle.authentication()) {
      case AwsAuthentication.AwsStaticCredentialsAuthentication staticAuth ->
          backendBuilder
              .awsAccessKey(staticAuth.accessKey())
              .awsSecretAccessKey(staticAuth.secretKey());
      case AwsAuthentication.AwsDefaultCredentialsChainAuthentication ignored ->
          backendBuilder.awsCredentialsProvider(DefaultCredentialsProvider.builder().build());
      case AwsAuthentication.AwsApiKeyAuthentication apiKeyAuth ->
          backendBuilder.apiKey(apiKeyAuth.apiKey());
    }

    final var bedrockMantleBackend = backendBuilder.build();
    builder.backend(bedrockMantleBackend);
    return URI.create(bedrockMantleBackend.baseUrl());
  }

  /**
   * Delegates to the Anthropic SDK's own {@link FoundryBackend}. The SDK owns base-URL
   * normalization (appending {@code /anthropic} if missing) and per-request authorization. Returns
   * the base URL of the built SDK backend, which the client connects to.
   */
  private static URI applyFoundryBackend(
      AnthropicOkHttpClient.Builder builder,
      AnthropicFoundryBackend foundryBackend,
      FoundryCredentialResolver foundryCredentialResolver,
      @Nullable Duration timeout) {
    final var foundry = foundryBackend.foundry();
    final var backendBuilder = FoundryBackend.builder().baseUrl(foundry.endpoint());

    switch (foundry.authentication()) {
      case FoundryAuthentication.ApiKeyAuthentication apiKeyAuth ->
          backendBuilder.apiKey(apiKeyAuth.apiKey());
      case FoundryAuthentication.ClientCredentialsAuthentication clientCredentials ->
          backendBuilder.bearerTokenSupplier(
              foundryCredentialResolver.bearerTokenSupplier(clientCredentials, timeout));
      case FoundryAuthentication.ManagedIdentityAuthentication managedIdentity ->
          backendBuilder.bearerTokenSupplier(
              foundryCredentialResolver.bearerTokenSupplier(managedIdentity, timeout));
    }

    final var sdkFoundryBackend = backendBuilder.build();
    builder.backend(sdkFoundryBackend);
    return URI.create(sdkFoundryBackend.baseUrl());
  }
}
