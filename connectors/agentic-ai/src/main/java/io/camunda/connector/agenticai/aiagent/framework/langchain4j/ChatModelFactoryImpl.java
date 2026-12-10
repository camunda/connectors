/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.framework.langchain4j;

import com.azure.core.http.HttpClient;
import com.azure.core.util.HttpClientOptions;
import com.azure.identity.AzureAuthorityHosts;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.genai.Client;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.azure.AzureOpenAiChatModel;
import dev.langchain4j.model.bedrock.BedrockChatModel;
import dev.langchain4j.model.bedrock.BedrockChatRequestParameters;
import dev.langchain4j.model.google.genai.GoogleGenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import io.camunda.connector.agenticai.aiagent.framework.langchain4j.provider.AwsBedrockRuntimeAuthenticationCustomizer;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AnthropicProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureApiKeyAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.AzureOpenAiProviderConfiguration.AzureAuthentication.AzureClientCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.BedrockProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.GoogleVertexAiProviderConfiguration.GoogleVertexAiConnection;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiCompatibleProviderConfiguration.OpenAiCompatibleAuthentication;
import io.camunda.connector.agenticai.aiagent.model.request.provider.OpenAiProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.ProviderConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.provider.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.autoconfigure.AgenticAiConnectorsConfigurationProperties;
import io.camunda.connector.api.error.ConnectorInputException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import okhttp3.OkHttpClient;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;

public class ChatModelFactoryImpl implements ChatModelFactory {

  private static final Logger LOGGER = LoggerFactory.getLogger(ChatModelFactoryImpl.class);

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);

  private static final String GOOGLE_CLOUD_PLATFORM_SCOPE =
      "https://www.googleapis.com/auth/cloud-platform";

  private final AgenticAiConnectorsConfigurationProperties.ChatModelProperties chatModelProperties;
  private final ChatModelHttpProxySupport proxySupport;
  private final GoogleAuthHttpProxySupport googleAuthHttpProxySupport;

  public ChatModelFactoryImpl(
      AgenticAiConnectorsConfigurationProperties agenticAiConnectorsConfigurationProperties,
      ChatModelHttpProxySupport proxySupport,
      GoogleAuthHttpProxySupport googleAuthHttpProxySupport) {
    this.chatModelProperties = agenticAiConnectorsConfigurationProperties.aiagent().chatModel();
    this.proxySupport = proxySupport;
    this.googleAuthHttpProxySupport = googleAuthHttpProxySupport;
  }

  @Override
  public CloseableChatModel createChatModel(ProviderConfiguration providerConfiguration) {
    return switch (providerConfiguration) {
      case AnthropicProviderConfiguration anthropic -> createAnthropicChatModel(anthropic);
      case AzureOpenAiProviderConfiguration azureOpenAi -> createAzureOpenAiChatModel(azureOpenAi);
      case BedrockProviderConfiguration bedrock -> createBedrockChatModel(bedrock);
      case GoogleVertexAiProviderConfiguration vertexAi -> createGoogleVertexAiChatModel(vertexAi);
      case OpenAiProviderConfiguration openai -> createOpenaiChatModel(openai);
      case OpenAiCompatibleProviderConfiguration openaiCompatible ->
          createOpenaiCompatibleChatModel(openaiCompatible);
    };
  }

  protected CloseableChatModel createAnthropicChatModel(
      AnthropicProviderConfiguration configuration) {
    final var connection = configuration.anthropic();
    final var apiTimeout = deriveTimeoutSetting(connection.timeouts());
    final var http = proxySupport.createJdkHttpClientBuilder();
    final var builder =
        AnthropicChatModel.builder()
            .apiKey(connection.authentication().apiKey())
            .modelName(connection.model().model())
            .timeout(apiTimeout)
            .httpClientBuilder(http.connectTimeout(CONNECT_TIMEOUT).readTimeout(apiTimeout));

    Optional.ofNullable(connection.endpoint()).ifPresent(builder::baseUrl);

    final var modelParameters = connection.model().parameters();
    if (modelParameters != null) {
      Optional.ofNullable(modelParameters.maxTokens()).ifPresent(builder::maxTokens);
      Optional.ofNullable(modelParameters.temperature()).ifPresent(builder::temperature);
      Optional.ofNullable(modelParameters.topP()).ifPresent(builder::topP);
      Optional.ofNullable(modelParameters.topK()).ifPresent(builder::topK);
    }

    return new CloseableChatModelDelegate(builder.build(), http);
  }

  protected CloseableChatModel createAzureOpenAiChatModel(
      AzureOpenAiProviderConfiguration configuration) {
    final var connection = configuration.azureOpenAi();
    final var apiTimeout = deriveTimeoutSetting(connection.timeouts());

    final var builder =
        AzureOpenAiChatModel.builder()
            .endpoint(connection.endpoint())
            .deploymentName(configuration.azureOpenAi().model().deploymentName())
            .timeout(apiTimeout);

    proxySupport.createAzureProxyOptions(connection.endpoint()).ifPresent(builder::proxyOptions);

    switch (connection.authentication()) {
      case AzureApiKeyAuthentication azureApiKeyAuthentication ->
          builder.apiKey(azureApiKeyAuthentication.apiKey());
      case AzureClientCredentialsAuthentication auth -> {
        ClientSecretCredentialBuilder clientSecretCredentialBuilder =
            new ClientSecretCredentialBuilder()
                .clientId(auth.clientId())
                .clientSecret(auth.clientSecret())
                .tenantId(auth.tenantId());
        if (StringUtils.isNotBlank(auth.authorityHost())) {
          clientSecretCredentialBuilder.authorityHost(auth.authorityHost());
        }
        proxySupport
            .createAzureProxyOptions(AzureAuthorityHosts.AZURE_PUBLIC_CLOUD)
            .map(proxyOptions ->
                HttpClient.createDefault(new HttpClientOptions().setProxyOptions(proxyOptions)))
            .ifPresent(clientSecretCredentialBuilder::httpClient);
        builder.tokenCredential(clientSecretCredentialBuilder.build());
      }
    }

    final var modelParameters = connection.model().parameters();
    if (modelParameters != null) {
      Optional.ofNullable(modelParameters.maxTokens()).ifPresent(builder::maxTokens);
      Optional.ofNullable(modelParameters.temperature()).ifPresent(builder::temperature);
      Optional.ofNullable(modelParameters.topP()).ifPresent(builder::topP);
    }

    // AzureOpenAiChatModel / OpenAIClient / NettyAsyncHttpClient expose no close/dispose API.
    return new CloseableChatModelDelegate(builder.build(), () -> {});
  }

  protected CloseableChatModel createBedrockChatModel(BedrockProviderConfiguration configuration) {
    final var connection = configuration.bedrock();
    final var apiTimeout = deriveTimeoutSetting(connection.timeouts());

    final var bedrockRuntimeClient = createBedrockClient(connection, apiTimeout);
    final var builder =
        BedrockChatModel.builder()
            .client(bedrockRuntimeClient)
            .modelId(connection.model().model())
            .timeout(apiTimeout);

    applyBedrockModelParametersIfPresent(connection, builder);

    return new CloseableChatModelDelegate(builder.build(), bedrockRuntimeClient);
  }

  private BedrockRuntimeClient createBedrockClient(
      BedrockProviderConfiguration.BedrockConnection connection, Duration apiTimeout) {
    var bedrockClientBuilder =
        BedrockRuntimeClient.builder().region(Region.of(connection.region()));
    var overrideClientConfigurationBuilder = ClientOverrideConfiguration.builder();

    var authenticationCustomizer = AwsBedrockRuntimeAuthenticationCustomizer.createFor(connection);
    authenticationCustomizer.provideAuthenticationMechanism(
        bedrockClientBuilder, overrideClientConfigurationBuilder);

    URI endpointOverride = null;
    if (connection.endpoint() != null) {
      endpointOverride = URI.create(connection.endpoint());
      bedrockClientBuilder.endpointOverride(endpointOverride);
    }

    overrideClientConfigurationBuilder.apiCallTimeout(apiTimeout);

    // Align the underlying Apache HTTP socket timeout with the high-level API call timeout so
    // long-running LLM responses are not killed by the Apache default socket timeout of 30 seconds.
    bedrockClientBuilder.httpClientBuilder(
        proxySupport
            .createAwsHttpClientBuilder(endpointOverride)
            .connectionTimeout(CONNECT_TIMEOUT)
            .socketTimeout(apiTimeout));

    bedrockClientBuilder.overrideConfiguration(overrideClientConfigurationBuilder.build());

    return bedrockClientBuilder.build();
  }

  private void applyBedrockModelParametersIfPresent(
      BedrockProviderConfiguration.BedrockConnection connection, BedrockChatModel.Builder builder) {
    final var modelParameters = connection.model().parameters();
    if (modelParameters == null) {
      return;
    }

    final var requestParametersBuilder = BedrockChatRequestParameters.builder();
    Optional.ofNullable(modelParameters.maxTokens())
        .ifPresent(requestParametersBuilder::maxOutputTokens);
    Optional.ofNullable(modelParameters.temperature())
        .ifPresent(requestParametersBuilder::temperature);
    Optional.ofNullable(modelParameters.topP()).ifPresent(requestParametersBuilder::topP);

    builder.defaultRequestParameters(requestParametersBuilder.build());
  }

  protected CloseableChatModel createGoogleVertexAiChatModel(
      GoogleVertexAiProviderConfiguration vertexAi) {
    final var connection = vertexAi.googleVertexAi();
    final var client = createGoogleGenAiClient(connection);

    final var builder =
        GoogleGenAiChatModel.builder()
            .client(client)
            .modelName(connection.model().model())
            .maxRetries(0);

    final var modelParameters = connection.model().parameters();
    if (modelParameters != null) {
      Optional.ofNullable(modelParameters.maxOutputTokens()).ifPresent(builder::maxOutputTokens);
      Optional.ofNullable(modelParameters.temperature()).ifPresent(builder::temperature);
      Optional.ofNullable(modelParameters.topP()).ifPresent(builder::topP);
      Optional.ofNullable(modelParameters.topK()).ifPresent(builder::topK);
    }

    // GoogleGenAiChatModel is not AutoCloseable and never exposes its client, so we build the
    // client ourselves and close that instead - otherwise every job execution leaks the OkHttp
    // dispatcher and connection pool.
    return new CloseableChatModelDelegate(builder.build(), client);
  }

  private Client createGoogleGenAiClient(GoogleVertexAiConnection connection) {
    final var apiTimeout = deriveTimeoutSetting(connection.timeouts());

    final var httpOptions =
        HttpOptions.builder()
            .retryOptions(HttpRetryOptions.builder().attempts(1).build())
            .timeout(toGoogleGenAiTimeoutMillis(apiTimeout));

    Optional.ofNullable(connection.endpoint())
        .filter(StringUtils::isNotBlank)
        .ifPresent(httpOptions::baseUrl);

    final var clientBuilder =
        Client.builder()
            .vertexAI(true)
            .project(connection.projectId())
            .location(connection.region())
            .httpOptions(httpOptions.build());

    // Without a proxy, the SDK would build its own client, and that client follows redirects. This
    // client has the same timeouts as the SDK's own client.
    final var httpClient =
        proxySupport
            .createGoogleGenAiHttpClient(connection.endpoint(), connection.region())
            .orElseGet(() ->
                new OkHttpClient.Builder()
                    .connectTimeout(Duration.ZERO)
                    .readTimeout(Duration.ZERO)
                    .writeTimeout(Duration.ZERO)
                    .followRedirects(false)
                    .build());
    clientBuilder.clientOptions(ClientOptions.builder().customHttpClient(httpClient).build());

    if (connection.authentication() instanceof ServiceAccountCredentialsAuthentication sac) {
      clientBuilder.credentials(createGoogleServiceAccountCredentials(sac));
    }

    try {
      // application default credentials are resolved eagerly here
      return clientBuilder.build();
    } catch (GenAiIOException | IllegalArgumentException e) {
      LOGGER.error("Failed to create Google Vertex AI client", e);
      throw new ConnectorInputException("Failed to create Google Vertex AI client", e);
    }
  }

  /**
   * {@code HttpOptions.timeout} only accepts an {@code Integer} millisecond value, while the
   * connector accepts any positive {@link Duration}. Values above {@code Integer.MAX_VALUE} ms
   * (~24.8 days) would silently overflow on a raw cast, so reject them with a clear input error
   * instead.
   */
  private int toGoogleGenAiTimeoutMillis(Duration apiTimeout) {
    final var timeoutMillis = apiTimeout.toMillis();
    if (timeoutMillis > Integer.MAX_VALUE) {
      throw new ConnectorInputException(
          "Configured timeout of %s exceeds the maximum supported by the Google GenAI SDK (%dms)"
              .formatted(apiTimeout, Integer.MAX_VALUE));
    }

    return (int) timeoutMillis;
  }

  private GoogleCredentials createGoogleServiceAccountCredentials(
      ServiceAccountCredentialsAuthentication sac) {
    try {
      // Credentials read from a key file carry no scopes. google-genai only scopes the application
      // default credentials it resolves itself and passes these through verbatim, so without this
      // the token request fails with invalid_scope.
      return ServiceAccountCredentials.fromStream(
              new ByteArrayInputStream(sac.jsonKey().getBytes(StandardCharsets.UTF_8)),
              googleAuthHttpProxySupport.httpTransportFactory())
          .createScoped(GOOGLE_CLOUD_PLATFORM_SCOPE);
    } catch (IOException e) {
      LOGGER.error("Failed to parse service account credentials", e);
      throw new ConnectorInputException(
          "Authentication failed for provided service account credentials", e);
    }
  }

  protected CloseableChatModel createOpenaiChatModel(OpenAiProviderConfiguration configuration) {
    final var connection = configuration.openai();
    final var apiTimeout = deriveTimeoutSetting(connection.timeouts());
    final var http = proxySupport.createJdkHttpClientBuilder();
    final var builder =
        OpenAiChatModel.builder()
            .apiKey(connection.authentication().apiKey())
            .modelName(connection.model().model())
            .timeout(apiTimeout)
            .httpClientBuilder(http.connectTimeout(CONNECT_TIMEOUT).readTimeout(apiTimeout));

    Optional.ofNullable(connection.authentication().organizationId())
        .ifPresent(builder::organizationId);
    Optional.ofNullable(connection.authentication().projectId()).ifPresent(builder::projectId);

    final var modelParameters = connection.model().parameters();
    if (modelParameters != null) {
      final var requestParametersBuilder = OpenAiChatRequestParameters.builder();
      Optional.ofNullable(modelParameters.maxCompletionTokens())
          .ifPresent(requestParametersBuilder::maxCompletionTokens);
      Optional.ofNullable(modelParameters.temperature())
          .ifPresent(requestParametersBuilder::temperature);
      Optional.ofNullable(modelParameters.topP()).ifPresent(requestParametersBuilder::topP);

      builder.defaultRequestParameters(requestParametersBuilder.build());
    }

    return new CloseableChatModelDelegate(builder.build(), http);
  }

  protected CloseableChatModel createOpenaiCompatibleChatModel(
      OpenAiCompatibleProviderConfiguration configuration) {
    final var connection = configuration.openaiCompatible();
    final var apiTimeout = deriveTimeoutSetting(connection.timeouts());
    final var http = proxySupport.createJdkHttpClientBuilder();
    final var builder =
        OpenAiChatModel.builder()
            .modelName(connection.model().model())
            .baseUrl(connection.endpoint())
            .timeout(apiTimeout)
            .httpClientBuilder(http.connectTimeout(CONNECT_TIMEOUT).readTimeout(apiTimeout));

    Optional.ofNullable(connection.authentication())
        .map(OpenAiCompatibleAuthentication::apiKey)
        .filter(StringUtils::isNotBlank)
        .ifPresent(apiKey -> {
          builder.apiKey(apiKey);
          if (connection.headers() != null) {
            if (connection.headers().keySet().stream()
                .anyMatch("Authorization"::equalsIgnoreCase)) {
              LOGGER.warn(
                  "Both API key and Authorization header are set. The API key will be ignored.");
              builder.apiKey(null);
            }
          }
        });
    Optional.ofNullable(connection.headers()).ifPresent(builder::customHeaders);
    Optional.ofNullable(connection.queryParameters()).ifPresent(builder::customQueryParams);

    final var modelParameters = connection.model().parameters();
    if (modelParameters != null) {
      final var requestParametersBuilder = OpenAiChatRequestParameters.builder();
      Optional.ofNullable(modelParameters.maxCompletionTokens())
          .ifPresent(requestParametersBuilder::maxCompletionTokens);
      Optional.ofNullable(modelParameters.temperature())
          .ifPresent(requestParametersBuilder::temperature);
      Optional.ofNullable(modelParameters.topP()).ifPresent(requestParametersBuilder::topP);
      Optional.ofNullable(modelParameters.customParameters())
          .ifPresent(requestParametersBuilder::customParameters);

      builder.defaultRequestParameters(requestParametersBuilder.build());
    }

    return new CloseableChatModelDelegate(builder.build(), http);
  }

  private Duration deriveTimeoutSetting(TimeoutConfiguration timeoutConfiguration) {
    var derivedTimeout =
        Optional.ofNullable(timeoutConfiguration)
            .map(TimeoutConfiguration::timeout)
            .filter(Duration::isPositive)
            .or(() -> Optional.of(chatModelProperties.api().defaultTimeout()))
            .get();

    if (LOGGER.isDebugEnabled()) {
      LOGGER.debug(
          "Setting model call timeout to {} for executing requests against the LLM provider",
          derivedTimeout);
    }

    return derivedTimeout;
  }
}
