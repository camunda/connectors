/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.autoconfigure;

import static io.camunda.connector.agenticai.autoconfigure.ApplicationContextAssertions.assertDoesNotHaveAnyBeansOf;
import static io.camunda.connector.agenticai.autoconfigure.ApplicationContextAssertions.assertHasAllBeansOf;
import static io.camunda.connector.agenticai.autoconfigure.ApplicationContextAssertions.assertHasAllBeansOfAtLeastOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.mcp.client.*;
import io.camunda.connector.agenticai.mcp.client.execution.McpClientExecutor;
import io.camunda.connector.agenticai.mcp.client.framework.bootstrap.McpClientHeadersSupplierFactory;
import io.camunda.connector.agenticai.mcp.client.framework.mcpsdk.McpSdkClientFactory;
import io.camunda.connector.agenticai.mcp.client.handler.McpClientHandler;
import io.camunda.connector.agenticai.mcp.client.handler.McpRemoteClientHandler;
import io.camunda.connector.agenticai.mcp.discovery.McpClientGatewayToolDefinitionResolver;
import io.camunda.connector.agenticai.mcp.discovery.McpClientGatewayToolHandler;
import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.runtime.core.config.OutboundConnectorConfiguration;
import io.camunda.connector.runtime.core.outbound.DefaultOutboundConnectorFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
public class McpAutoConfigurationTest {

  // this will need to be updated in case we support different frameworks
  private static final List<Class<?>> SHARED_MCP_CLIENT_BEANS =
      List.of(
          McpClientFactory.class,
          McpClientResultDocumentHandler.class,
          McpClientHeadersSupplierFactory.class,
          McpClientExecutor.class);

  private static final List<Class<?>> MCP_SDK_MCP_CLIENT_BEANS = List.of(McpSdkClientFactory.class);

  private static final List<Class<?>> REMOTE_MCP_CLIENT_BEANS =
      List.of(
          McpRemoteClientFunction.class,
          McpRemoteClientV0Function.class,
          McpRemoteClientHandler.class);

  private static final List<Class<?>> RUNTIME_MCP_CLIENT_BEANS =
      List.of(
          McpClientFunction.class,
          McpClientV0Function.class,
          McpClientHandler.class,
          McpClientRegistry.class);

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(TestConfig.class)
          .withUserConfiguration(AgenticAiConnectorsAutoConfiguration.class);

  @Test
  void enablesMcpDiscoveryByDefault() {
    contextRunner.run(context -> {
      assertThat(context).hasSingleBean(McpClientGatewayToolDefinitionResolver.class);
      assertThat(context).hasSingleBean(McpClientGatewayToolHandler.class);
    });
  }

  @Test
  void disablesMcpDiscoveryIfConfigured() {
    contextRunner
        .withPropertyValues("camunda.connector.agenticai.mcp.discovery.enabled=false")
        .run(context -> {
          assertThat(context).doesNotHaveBean(McpClientGatewayToolDefinitionResolver.class);
          assertThat(context).doesNotHaveBean(McpClientGatewayToolHandler.class);
        });
  }

  @Test
  void enablesRemoteMcpClientIntegrationByDefault() {
    contextRunner.run(context -> {
      assertHasAllBeansOf(context, SHARED_MCP_CLIENT_BEANS);
      assertHasAllBeansOf(context, REMOTE_MCP_CLIENT_BEANS);
    });
  }

  @Test
  void disablesRemoteMcpClientIntegrationIfConfigured() {
    contextRunner
        .withPropertyValues("camunda.connector.agenticai.mcp.remote-client.enabled=false")
        .run(context -> {
          assertDoesNotHaveAnyBeansOf(context, MCP_SDK_MCP_CLIENT_BEANS);
          assertDoesNotHaveAnyBeansOf(context, SHARED_MCP_CLIENT_BEANS);
          assertDoesNotHaveAnyBeansOf(context, REMOTE_MCP_CLIENT_BEANS);
        });
  }

  @Test
  void doesNotEnableRuntimeMcpClientIntegrationByDefault() {
    contextRunner.run(context -> assertDoesNotHaveAnyBeansOf(context, RUNTIME_MCP_CLIENT_BEANS));
  }

  @Test
  void enablesRuntimeMcpClientIntegrationIfConfigured() {
    contextRunner
        .withPropertyValues("camunda.connector.agenticai.mcp.client.enabled=true")
        .run(context -> {
          assertHasAllBeansOfAtLeastOnce(context, SHARED_MCP_CLIENT_BEANS);
          assertHasAllBeansOf(context, RUNTIME_MCP_CLIENT_BEANS);
        });
  }

  @Test
  void doesNotContainAnyMcpClientIntegrationsIfAllDisabled() {
    contextRunner
        .withPropertyValues(
            "camunda.connector.agenticai.mcp.client.enabled=false",
            "camunda.connector.agenticai.mcp.remote-client.enabled=false")
        .run(context -> {
          assertDoesNotHaveAnyBeansOf(context, SHARED_MCP_CLIENT_BEANS);
          assertDoesNotHaveAnyBeansOf(context, REMOTE_MCP_CLIENT_BEANS);
          assertDoesNotHaveAnyBeansOf(context, RUNTIME_MCP_CLIENT_BEANS);
        });
  }

  @Test
  void registersFunctionsForVersion0And1JobTypes() {
    contextRunner
        .withPropertyValues("camunda.connector.agenticai.mcp.client.enabled=true")
        .run(context ->
            assertThat(context.getBeansOfType(OutboundConnectorFunction.class).values())
                .extracting(
                    function -> function.getClass().getAnnotation(OutboundConnector.class).type())
                .contains(
                    "io.camunda.agenticai:mcpclient:0",
                    "io.camunda.agenticai:mcpclient:1",
                    "io.camunda.agenticai:mcpremoteclient:0",
                    "io.camunda.agenticai:mcpremoteclient:1"));
  }

  @Test
  void appliesHistoricalTimeoutOverridesToVersion0JobTypes() {
    contextRunner
        .withPropertyValues("camunda.connector.agenticai.mcp.client.enabled=true")
        .run(context -> {
          var factory =
              new DefaultOutboundConnectorFactory(
                  new ObjectMapper(),
                  null,
                  List.copyOf(context.getBeansOfType(OutboundConnectorFunction.class).values()),
                  List.of(),
                  Map.of(
                          "CONNECTOR_MCP_CLIENT_TIMEOUT", "1000",
                          "CONNECTOR_MCP_REMOTE_CLIENT_TIMEOUT", "2000")
                      ::get);

          assertThat(factory.getConfigurations())
              .filteredOn(
                  configuration -> configuration.type().startsWith("io.camunda.agenticai:mcp"))
              .extracting(
                  OutboundConnectorConfiguration::type, OutboundConnectorConfiguration::timeout)
              .containsExactlyInAnyOrder(
                  tuple("io.camunda.agenticai:mcpclient:0", 1000L),
                  tuple("io.camunda.agenticai:mcpclient:1", null),
                  tuple("io.camunda.agenticai:mcpremoteclient:0", 2000L),
                  tuple("io.camunda.agenticai:mcpremoteclient:1", null));
        });
  }

  @Test
  void startsAndWarnsOnceIfRemovedLangchain4jFrameworkIsConfigured(CapturedOutput output) {
    contextRunner
        .withPropertyValues(
            "camunda.connector.agenticai.mcp.client.enabled=true",
            "camunda.connector.agenticai.mcp.client.framework=langchain4j",
            "camunda.connector.agenticai.mcp.remote-client.framework=langchain4j")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertHasAllBeansOf(context, RUNTIME_MCP_CLIENT_BEANS);
          assertHasAllBeansOf(context, REMOTE_MCP_CLIENT_BEANS);
          assertThat(output.getOut())
              .containsOnlyOnce(
                  "The MCP client framework 'langchain4j' was removed, the MCP SDK is used instead. Remove the properties [camunda.connector.agenticai.mcp.client.framework, camunda.connector.agenticai.mcp.remote-client.framework].");
        });
  }

  @Test
  void doesNotWarnIfRemovedFrameworkIsNotConfigured(CapturedOutput output) {
    contextRunner.run(context -> {
      assertThat(context).hasNotFailed();
      assertThat(output.getOut())
          .doesNotContain("The MCP client framework 'langchain4j' was removed");
    });
  }
}
