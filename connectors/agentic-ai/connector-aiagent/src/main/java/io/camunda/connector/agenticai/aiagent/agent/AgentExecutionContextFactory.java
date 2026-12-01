/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.agent;

import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.request.DocumentsConfiguration;
import io.camunda.connector.agenticai.aiagent.model.request.ResponseFormatConfiguration.JsonResponseFormatConfiguration;
import io.camunda.connector.agenticai.aiagent.request.AgentSubProcessV1Request;
import io.camunda.connector.agenticai.aiagent.request.AgentSubProcessV2Request;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskV1Request;
import io.camunda.connector.agenticai.aiagent.request.AgentTaskV2Request;
import io.camunda.connector.agenticai.aiagent.request.V1ToV2ProviderConfigurationMapper;
import io.camunda.connector.agenticai.common.jsonschema.JsonSchemaLimits;
import io.camunda.connector.agenticai.tools.schema.processdefinition.ProcessDefinitionAdHocToolElementsResolver;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the execution context of both AI Agent flavors. The {@link
 * V1ToV2ProviderConfigurationMapper} maps the v1 provider configuration of a v1 request to its v2
 * equivalent. A v2 request keeps its provider configuration.
 */
public class AgentExecutionContextFactory
    implements AgentTaskExecutionContextFactory, AgentSubProcessExecutionContextFactory {

  /** The deprecated v1 connector gives a new agent instance no agent instance feature. */
  private static final List<String> V1_NEW_INSTANCE_FEATURES = List.of();

  private final ProcessDefinitionAdHocToolElementsResolver toolElementsResolver;
  private final V1ToV2ProviderConfigurationMapper providerConfigurationMapper;
  private final JsonSchemaLimits responseSchemaLimits;

  public AgentExecutionContextFactory(
      ProcessDefinitionAdHocToolElementsResolver toolElementsResolver,
      V1ToV2ProviderConfigurationMapper providerConfigurationMapper,
      JsonSchemaLimits responseSchemaLimits) {
    this.toolElementsResolver = toolElementsResolver;
    this.providerConfigurationMapper = providerConfigurationMapper;
    this.responseSchemaLimits = responseSchemaLimits;
  }

  @Override
  public AgentTaskExecutionContext taskContext(
      OutboundConnectorContext context, AgentTaskV1Request request) {
    return withResponseSchemaWithinLimits(
        new AgentTaskExecutionContext(
            context.getJobContext(),
            context,
            request.data(),
            providerConfigurationMapper.map(request.provider()),
            toolElementsResolver,
            V1_NEW_INSTANCE_FEATURES));
  }

  @Override
  public AgentTaskExecutionContext taskContext(
      OutboundConnectorContext context, AgentTaskV2Request request) {
    return withResponseSchemaWithinLimits(
        new AgentTaskExecutionContext(
            context.getJobContext(),
            context,
            request.data(),
            request.provider(),
            toolElementsResolver,
            v2NewInstanceFeatures(request.data().documents())));
  }

  @Override
  public AgentSubProcessExecutionContext subProcessContext(
      OutboundConnectorContext context, AgentSubProcessV1Request request) {
    return withResponseSchemaWithinLimits(
        new AgentSubProcessExecutionContext(
            context.getJobContext(),
            context,
            request.data(),
            request.agentContext(),
            request.toolCallResults(),
            request.toolElements(),
            providerConfigurationMapper.map(request.provider()),
            V1_NEW_INSTANCE_FEATURES));
  }

  @Override
  public AgentSubProcessExecutionContext subProcessContext(
      OutboundConnectorContext context, AgentSubProcessV2Request request) {
    return withResponseSchemaWithinLimits(
        new AgentSubProcessExecutionContext(
            context.getJobContext(),
            context,
            request.data(),
            request.agentContext(),
            request.toolCallResults(),
            request.toolElements(),
            request.provider(),
            v2NewInstanceFeatures(request.data().documents())));
  }

  /**
   * Returns the execution context when its response format has no JSON schema, or a schema within
   * the limits of the response schema.
   *
   * @throws ConnectorException with code {@code RESPONSE_SCHEMA_INVALID} when the JSON schema of
   *     the response format is nested deeper or is larger than the limits allow
   */
  private <T extends AgentExecutionContext> T withResponseSchemaWithinLimits(T executionContext) {
    final var response = executionContext.configuration().response();
    if (response != null
        && response.format() instanceof JsonResponseFormatConfiguration json
        && json.schema() != null) {
      try {
        responseSchemaLimits.requireWithin("The response JSON schema", json.schema());
      } catch (IllegalArgumentException e) {
        throw new ConnectorException(
            AgentErrorCodes.ERROR_CODE_RESPONSE_SCHEMA_INVALID, e.getMessage(), e);
      }
    }
    return executionContext;
  }

  /**
   * The features of a new agent instance of a v2 connector: the runtime tools, and the documents
   * feature when the agent uses document references.
   */
  private static List<String> v2NewInstanceFeatures(DocumentsConfiguration documents) {
    final var features = new ArrayList<String>();
    features.add(AgentFeatures.RUNTIME_TOOLS);
    if (documents.references()) {
      features.add(AgentFeatures.DOCUMENTS);
    }
    return List.copyOf(features);
  }
}
