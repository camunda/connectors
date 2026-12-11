/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.embeddingmodel;

import com.azure.identity.ClientSecretCredential;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.google.api.client.http.GenericUrl;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import dev.langchain4j.http.client.jdk.JdkHttpClientBuilder;
import dev.langchain4j.model.azure.AzureOpenAiEmbeddingModel;
import dev.langchain4j.model.bedrock.BedrockTitanEmbeddingModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.model.embedding.models.AzureOpenAiEmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.AzureOpenAiEmbeddingModelProvider.AzureAuthentication;
import io.camunda.connector.model.embedding.models.BedrockEmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.BedrockModels;
import io.camunda.connector.model.embedding.models.EmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider.GoogleVertexAiAuthentication.ApplicationDefaultCredentialsAuthentication;
import io.camunda.connector.model.embedding.models.GoogleVertexAiEmbeddingModelProvider.GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication;
import io.camunda.connector.model.embedding.models.OpenAiEmbeddingModelProvider;
import io.camunda.connector.util.GoogleAuthHttpProxySupport;
import io.camunda.connector.util.ProxyUtil;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;

public class DefaultEmbeddingModelFactory {

  private static final Logger LOGGER = LoggerFactory.getLogger(DefaultEmbeddingModelFactory.class);
  private static final String VERTEX_AI_SCOPE = "https://www.googleapis.com/auth/cloud-platform";
  private static final int VERTEX_AI_DEFAULT_MAX_RETRIES = 2;
  private final ProxyConfiguration proxyConfig;
  private final JdkHttpClientProxyConfigurator proxyConfigurator;
  private GoogleAuthHttpProxySupport googleAuthProxySupport;

  public DefaultEmbeddingModelFactory(ProxyConfiguration proxyConfig) {
    this.proxyConfig = proxyConfig;
    this.proxyConfigurator = new JdkHttpClientProxyConfigurator(proxyConfig);
  }

  public EmbeddingModel createEmbeddingModel(EmbeddingModelProvider embeddingModelProvider) {
    return switch (embeddingModelProvider) {
      case BedrockEmbeddingModelProvider bedrock -> createBedrockEmbeddingModel(bedrock);
      case OpenAiEmbeddingModelProvider openAi -> createOpenAiEmbeddingModel(openAi);
      case AzureOpenAiEmbeddingModelProvider azureOpenAi ->
          createAzureOpenAiEmbeddingModel(azureOpenAi);
      case GoogleVertexAiEmbeddingModelProvider vertexAi -> createVertexAiEmbeddingModel(vertexAi);
    };
  }

  private EmbeddingModel createAzureOpenAiEmbeddingModel(
      AzureOpenAiEmbeddingModelProvider azureOpenAiEmbeddingModelProvider) {
    final var azureOpenAi = azureOpenAiEmbeddingModelProvider.azureOpenAi();
    AzureOpenAiEmbeddingModel.Builder builder =
        AzureOpenAiEmbeddingModel.builder()
            .endpoint(azureOpenAi.endpoint())
            .deploymentName(azureOpenAi.deploymentName());

    configureAzureOpenAiProxy(builder, azureOpenAi.endpoint());

    Optional.ofNullable(azureOpenAi.dimensions()).ifPresent(builder::dimensions);
    Optional.ofNullable(azureOpenAi.maxRetries()).ifPresent(builder::maxRetries);
    Optional.ofNullable(azureOpenAi.customHeaders()).ifPresent(builder::customHeaders);

    switch (azureOpenAi.authentication()) {
      case AzureAuthentication.AzureApiKeyAuthentication apiKey -> builder.apiKey(apiKey.apiKey());
      case AzureAuthentication.AzureClientCredentialsAuthentication auth ->
          builder.tokenCredential(buildClientSecretCredential(auth));
    }
    return builder.build();
  }

  ClientSecretCredential buildClientSecretCredential(
      AzureAuthentication.AzureClientCredentialsAuthentication auth) {
    ClientSecretCredentialBuilder clientSecretCredentialBuilder =
        new ClientSecretCredentialBuilder()
            .clientId(auth.clientId())
            .clientSecret(auth.clientSecret())
            .tenantId(auth.tenantId());
    if (StringUtils.isNotBlank(auth.authorityHost())) {
      clientSecretCredentialBuilder.authorityHost(auth.authorityHost());
    }
    ProxyUtil.createAzureTokenHttpClient(proxyConfig)
        .ifPresent(clientSecretCredentialBuilder::httpClient);
    return clientSecretCredentialBuilder.build();
  }

  private void configureAzureOpenAiProxy(
      AzureOpenAiEmbeddingModel.Builder builder, String endpoint) {
    final var uri = URI.create(endpoint);
    if (uri.getScheme() == null) {
      throw new IllegalArgumentException("Invalid endpoint URI: " + endpoint);
    }
    // If connector proxy env vars are not present, the Azure OpenAI client will use the system
    // properties for proxy configuration.
    proxyConfig
        .getProxyDetails(uri.getScheme())
        .map(ProxyUtil::toAzureProxyOptions)
        .ifPresent(builder::proxyOptions);
  }

  private EmbeddingModel createBedrockEmbeddingModel(
      BedrockEmbeddingModelProvider bedrockEmbeddingModelProvider) {
    final var bedrock = bedrockEmbeddingModelProvider.bedrock();

    var builder =
        BedrockTitanEmbeddingModel.builder()
            .model(bedrock.resolveSelectedModelName())
            .dimensions(
                bedrock.modelName() == BedrockModels.TitanEmbedTextV2
                    ? bedrock.dimensions().getDimensions()
                    : null)
            .normalize(
                bedrock.modelName() == BedrockModels.TitanEmbedTextV2 ? bedrock.normalize() : null)
            .maxRetries(bedrock.maxRetries());

    var bedrockClientBuilder =
        BedrockRuntimeClient.builder()
            .region(Region.of(bedrock.region()))
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(bedrock.accessKey(), bedrock.secretKey())));

    // assuming the Bedrock client uses the HTTPS proxy settings, as the service endpoints are
    // HTTPS.
    SdkHttpClient httpClient =
        ProxyUtil.createAwsProxyAwareHttpClient(proxyConfig, ProxyConfiguration.SCHEME_HTTPS);
    bedrockClientBuilder.httpClient(httpClient);

    return builder.client(bedrockClientBuilder.build()).build();
  }

  private EmbeddingModel createOpenAiEmbeddingModel(
      OpenAiEmbeddingModelProvider openAiEmbeddingModelProvider) {
    final var openAi = openAiEmbeddingModelProvider.openAi();
    final var httpClientBuilder = HttpClient.newBuilder();
    proxyConfigurator.configure(httpClientBuilder);

    OpenAiEmbeddingModel.OpenAiEmbeddingModelBuilder builder =
        OpenAiEmbeddingModel.builder()
            .apiKey(openAi.apiKey())
            .modelName(openAi.modelName())
            .httpClientBuilder(new JdkHttpClientBuilder().httpClientBuilder(httpClientBuilder));

    Optional.ofNullable(openAi.organizationId()).ifPresent(builder::organizationId);
    Optional.ofNullable(openAi.projectId()).ifPresent(builder::projectId);
    Optional.ofNullable(openAi.baseUrl()).ifPresent(builder::baseUrl);
    Optional.ofNullable(openAi.customHeaders()).ifPresent(builder::customHeaders);
    Optional.ofNullable(openAi.dimensions()).ifPresent(builder::dimensions);
    Optional.ofNullable(openAi.maxRetries()).ifPresent(builder::maxRetries);

    return builder.build();
  }

  private EmbeddingModel createVertexAiEmbeddingModel(
      GoogleVertexAiEmbeddingModelProvider provider) {
    final var googleVertexAi = provider.googleVertexAi();
    final var publisher =
        StringUtils.isNotBlank(googleVertexAi.publisher())
            ? googleVertexAi.publisher()
            : GoogleVertexAiEmbeddingModelProvider.VERTEX_AI_DEFAULT_PUBLISHER;
    final GoogleCredentials credentials =
        switch (googleVertexAi.authentication()) {
          case ServiceAccountCredentialsAuthentication sac ->
              createGoogleServiceAccountCredentials(sac);
          case ApplicationDefaultCredentialsAuthentication ignored ->
              applicationDefaultCredentials();
        };

    return new VertexAiRestEmbeddingModel(
        googleAuthProxySupport().httpTransportFactory().create(),
        credentials.createScoped(VERTEX_AI_SCOPE),
        vertexAiPredictUrl(googleVertexAi, publisher),
        googleVertexAi.dimensions(),
        Optional.ofNullable(googleVertexAi.maxRetries()).orElse(VERTEX_AI_DEFAULT_MAX_RETRIES));
  }

  private static GenericUrl vertexAiPredictUrl(
      GoogleVertexAiEmbeddingModelProvider.Configuration googleVertexAi, String publisher) {
    final var predictUrl = new GenericUrl();
    predictUrl.setScheme(ProxyConfiguration.SCHEME_HTTPS);
    predictUrl.setHost(googleVertexAi.region() + "-aiplatform.googleapis.com");
    predictUrl.setPathParts(
        List.of(
            "",
            "v1",
            "projects",
            googleVertexAi.projectId(),
            "locations",
            googleVertexAi.region(),
            "publishers",
            publisher,
            "models",
            googleVertexAi.modelName() + ":predict"));
    return predictUrl;
  }

  private static GoogleCredentials applicationDefaultCredentials() {
    try {
      return GoogleCredentials.getApplicationDefault();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private synchronized GoogleAuthHttpProxySupport googleAuthProxySupport() {
    if (googleAuthProxySupport == null) {
      googleAuthProxySupport = new GoogleAuthHttpProxySupport(proxyConfig);
    }
    return googleAuthProxySupport;
  }

  ServiceAccountCredentials createGoogleServiceAccountCredentials(
      ServiceAccountCredentialsAuthentication sac) {
    try {
      return ServiceAccountCredentials.fromStream(
          new ByteArrayInputStream(sac.jsonKey().getBytes(StandardCharsets.UTF_8)),
          googleAuthProxySupport().httpTransportFactory());
    } catch (IOException e) {
      LOGGER.error("Failed to parse service account credentials", e);
      throw new ConnectorInputException(
          "Authentication failed for provided service account credentials", e);
    }
  }
}
