/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request.v1;

import static io.camunda.connector.agenticai.aiagent.model.request.v1.GoogleVertexAiProviderConfiguration.GOOGLE_VERTEX_AI_ID;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.camunda.connector.agenticai.aiagent.model.request.v1.shared.HttpUrl;
import io.camunda.connector.agenticai.aiagent.model.request.v1.shared.TimeoutConfiguration;
import io.camunda.connector.agenticai.aiagent.util.ConnectorUtils;
<<<<<<< HEAD:connectors/agentic-ai/connector-agentic-ai/src/main/java/io/camunda/connector/agenticai/aiagent/model/request/v1/GoogleVertexAiProviderConfiguration.java
=======
import io.camunda.connector.agenticai.common.validation.GoogleCloudRegion;
import io.camunda.connector.agenticai.common.validation.HttpUrl;
>>>>>>> e3cdd2be (fix: constrain the Vertex AI region to a host label (#11376)):connectors/agentic-ai/connector-aiagent/src/main/java/io/camunda/connector/agenticai/aiagent/request/v1/GoogleVertexAiProviderConfiguration.java
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateDiscriminatorProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertFalse;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

@TemplateSubType(id = GOOGLE_VERTEX_AI_ID, label = "Enterprise Agent Platform (Vertex AI)")
public record GoogleVertexAiProviderConfiguration(
    @Valid @NotNull GoogleVertexAiConnection googleVertexAi) implements ProviderConfiguration {

  @TemplateProperty(ignore = true)
  public static final String GOOGLE_VERTEX_AI_ID = "google-vertex-ai";

  @Override
  public String provider() {
    return GOOGLE_VERTEX_AI_ID;
  }

  @Override
  public String model() {
    return googleVertexAi.model.model();
  }

  public record GoogleVertexAiConnection(
      @NotBlank
          @TemplateProperty(
              group = "provider",
              label = "Project ID",
              description = "Specify Google Cloud project ID",
              type = TemplateProperty.PropertyType.String,
              feel = FeelMode.optional,
              constraints = @TemplateProperty.PropertyConstraints(notEmpty = true))
          String projectId,
      @NotBlank
          @GoogleCloudRegion
          @TemplateProperty(
              group = "provider",
              label = "Region",
              description = "Specify the region where AI inference should take place",
              type = TemplateProperty.PropertyType.String,
              feel = FeelMode.optional,
              constraints =
                  @TemplateProperty.PropertyConstraints(
                      notEmpty = true,
                      pattern =
                          @TemplateProperty.Pattern(
                              value = GoogleCloudRegion.TEMPLATE_PATTERN,
                              message = GoogleCloudRegion.TEMPLATE_MESSAGE)))
          String region,
      @HttpUrl
          @TemplateProperty(
              group = "provider",
              description = "Optional custom API endpoint",
              type = TemplateProperty.PropertyType.String,
              feel = FeelMode.optional,
              optional = true)
          @Nullable String endpoint,
      @Valid @NotNull GoogleVertexAiAuthentication authentication,
      @Valid @Nullable TimeoutConfiguration timeouts,
      @Valid @NotNull GoogleVertexAiProviderConfiguration.GoogleVertexAiModel model) {

    /**
     * The four-argument constructor predates {@code endpoint} and {@code timeouts} being added to
     * this record. Existing callers compiled against it must keep working, so it must remain as a
     * delegating overload rather than disappearing when new components are added.
     */
    public GoogleVertexAiConnection(
        String projectId,
        String region,
        GoogleVertexAiAuthentication authentication,
        GoogleVertexAiProviderConfiguration.GoogleVertexAiModel model) {
      this(projectId, region, null, authentication, null, model);
    }

    @AssertFalse(
        message =
            "Application default credentials for Enterprise Agent Platform (Vertex AI) are not supported on SaaS")
    public boolean isUsedInSaaS() {
      return ConnectorUtils.isSaaS()
          && authentication
              instanceof GoogleVertexAiAuthentication.ApplicationDefaultCredentialsAuthentication;
    }
  }

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  @JsonSubTypes({
    @JsonSubTypes.Type(
        value = GoogleVertexAiAuthentication.ServiceAccountCredentialsAuthentication.class,
        name = "serviceAccountCredentials"),
    @JsonSubTypes.Type(
        value = GoogleVertexAiAuthentication.ApplicationDefaultCredentialsAuthentication.class,
        name = "applicationDefaultCredentials"),
  })
  @TemplateDiscriminatorProperty(
      label = "Authentication",
      group = "provider",
      name = "type",
      defaultValue = "serviceAccountCredentials",
      description = "Specify the Enterprise Agent Platform (Vertex AI) authentication strategy.")
  public sealed interface GoogleVertexAiAuthentication {
    @TemplateSubType(id = "serviceAccountCredentials", label = "Service account credentials")
    record ServiceAccountCredentialsAuthentication(
        @NotBlank
            @TemplateProperty(
                group = "provider",
                label = "JSON key of the service account",
                description = "This is the key of the service account in JSON format.",
                feel = FeelMode.optional,
                constraints = @TemplateProperty.PropertyConstraints(notEmpty = true))
            String jsonKey)
        implements GoogleVertexAiAuthentication {
      @Override
      public String toString() {
        return "ServiceAccountCredentialsAuthentication{jsonKey=[REDACTED]}";
      }
    }

    @TemplateSubType(
        id = "applicationDefaultCredentials",
        label = "Application default credentials (Hybrid/Self-Managed only)")
    record ApplicationDefaultCredentialsAuthentication() implements GoogleVertexAiAuthentication {}
  }

  public record GoogleVertexAiModel(
      @NotBlank
          @TemplateProperty(
              group = "model",
              label = "Model",
              description =
                  "Specify the model ID. Details in the <a href=\"https://cloud.google.com/vertex-ai/docs/generative-ai/models\" target=\"_blank\">documentation</a>.",
              type = TemplateProperty.PropertyType.String,
              feel = FeelMode.optional,
              constraints = @TemplateProperty.PropertyConstraints(notEmpty = true))
          String model,
      @Valid GoogleVertexAiModelParameters parameters) {

    public record GoogleVertexAiModelParameters(
        @Min(0)
            @TemplateProperty(
                group = "model",
                label = "Maximum output tokens",
                tooltip =
                    "Maximum number of tokens that can be generated in the response. <br><br>Details in the <a href=\"https://cloud.google.com/vertex-ai/generative-ai/docs/model-reference/inference\" target=\"_blank\">documentation</a>.",
                type = TemplateProperty.PropertyType.Number,
                feel = FeelMode.required,
                optional = true)
            @Nullable Integer maxOutputTokens,
        @Min(0)
            @TemplateProperty(
                group = "model",
                label = "Temperature",
                tooltip =
                    "Controls the degree of randomness in token selection. <br><br>Details in the <a href=\"https://cloud.google.com/vertex-ai/generative-ai/docs/model-reference/inference\" target=\"_blank\">documentation</a>.",
                type = TemplateProperty.PropertyType.Number,
                feel = FeelMode.required,
                optional = true)
            @Nullable Float temperature,
        @Min(0)
            @TemplateProperty(
                group = "model",
                label = "top P",
                tooltip =
                    "Floating point number between 0 and 1. Recommended for advanced use cases only (you usually only need to use temperature). <br><br>Details in the <a href=\"https://cloud.google.com/vertex-ai/generative-ai/docs/model-reference/inference\" target=\"_blank\">documentation</a>.",
                type = TemplateProperty.PropertyType.Number,
                feel = FeelMode.required,
                optional = true)
            @Nullable Float topP,
        @Min(0)
            @TemplateProperty(
                group = "model",
                label = "top K",
                tooltip =
                    "Integer greater than 0. Recommended for advanced use cases only (you usually only need to use temperature). <br><br>Details in the <a href=\"https://cloud.google.com/vertex-ai/generative-ai/docs/model-reference/inference\" target=\"_blank\">documentation</a>.",
                type = TemplateProperty.PropertyType.Number,
                feel = FeelMode.required,
                optional = true)
            @Nullable Integer topK) {}
  }
}
