/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context;

import static io.camunda.connector.aws.AwsClientSupport.configureClient;

import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.aws.AwsUtils;
import io.camunda.connector.aws.context.model.request.AskOperation;
import io.camunda.connector.aws.context.model.request.AwsContextRequest;
import io.camunda.connector.aws.model.impl.AwsCredentialConfiguration;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.generator.java.annotation.ElementTemplate.PropertyGroup;
import java.time.Duration;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.services.context.ContextAsyncClient;
import software.amazon.awssdk.services.context.ContextClient;

@OutboundConnector(
    name = "AWS Context",
    inputVariables = {
      "authentication",
      "configuration",
      "agentContextId",
      "operation",
      "awsCredential"
    },
    type = "io.camunda:aws-context:1")
@ElementTemplate(
    engineVersion = "^8.11",
    id = "io.camunda.connectors.aws.context.v1",
    name = "AWS Context Connector",
    description =
        "Search, traverse and ask an AWS Context agent context, and send corrections back to it",
    documentationRef =
        "https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/aws-context/",
    inputDataClass = AwsContextRequest.class,
    configurations = {AwsCredentialConfiguration.class},
    version = 1,
    keywords = {
      "knowledge graph",
      "context graph",
      "agentic search",
      "business rules",
      "business glossary",
      "semantic layer",
      "human in the loop",
      "curation"
    },
    propertyGroups = {
      @PropertyGroup(id = "operation", label = "Operation"),
      @PropertyGroup(id = "authentication", label = "Authentication"),
      @PropertyGroup(id = "configuration", label = "Configuration"),
      @PropertyGroup(id = "search", label = "Search"),
      @PropertyGroup(id = "traverse", label = "Traverse"),
      @PropertyGroup(id = "ask", label = "Ask"),
      @PropertyGroup(id = "executeSql", label = "Run SQL query"),
      @PropertyGroup(id = "createChangeSet", label = "Send change set"),
      @PropertyGroup(id = "listCurationProposals", label = "List curation proposals"),
      @PropertyGroup(id = "getCurationProposal", label = "Get curation proposal"),
      @PropertyGroup(id = "acceptCurationProposal", label = "Accept curation proposal"),
      @PropertyGroup(id = "rejectCurationProposal", label = "Reject curation proposal"),
    },
    icon = "icon.svg")
public class AwsContextConnectorFunction implements OutboundConnectorFunction {

  // Ask (AgenticRetrieveStream) can run for up to 100 seconds, longer than the HTTP clients'
  // default 30 second read timeout. Only Ask uses the async (streaming) client.
  static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(120);

  @Override
  public Object execute(OutboundConnectorContext context) {
    var request = context.bindVariables(AwsContextRequest.class);
    AwsUtils.extractRegionOrDefault(request.getConfiguration(), null);
    try (var client =
            configureClient(ContextClient.builder(), request)
                .httpClientBuilder(ApacheHttpClient.builder().socketTimeout(SOCKET_TIMEOUT))
                .build();
        var asyncClient =
            request.getOperation() instanceof AskOperation
                ? configureClient(ContextAsyncClient.builder(), request)
                    .httpClientBuilder(
                        NettyNioAsyncHttpClient.builder().readTimeout(SOCKET_TIMEOUT))
                    .build()
                : null) {
      return new AwsContextExecutor(client, asyncClient).execute(request);
    }
  }
}
