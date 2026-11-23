/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.aiagent.AgentSubProcessV1Function;
import io.camunda.connector.agenticai.aiagent.AgentSubProcessV2Function;
import io.camunda.connector.agenticai.aiagent.AgentTaskV1Function;
import io.camunda.connector.agenticai.aiagent.AgentTaskV2Function;
import io.camunda.connector.agenticai.aiagent.agent.AgentConversationTurnInputComposer;
import io.camunda.connector.agenticai.aiagent.agent.AgentConversationTurnInputComposerImpl;
import io.camunda.connector.agenticai.aiagent.agent.AgentExecutionContextFactory;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializer;
import io.camunda.connector.agenticai.aiagent.agent.AgentInitializerImpl;
import io.camunda.connector.agenticai.aiagent.agent.AgentResponseHandler;
import io.camunda.connector.agenticai.aiagent.agent.AgentResponseHandlerImpl;
import io.camunda.connector.agenticai.aiagent.agent.AgentSubProcessExecutionContextFactory;
import io.camunda.connector.agenticai.aiagent.agent.AgentSubProcessRequestHandler;
import io.camunda.connector.agenticai.aiagent.agent.AgentTaskExecutionContextFactory;
import io.camunda.connector.agenticai.aiagent.agent.AgentTaskRequestHandler;
import io.camunda.connector.agenticai.aiagent.agent.AgentToolsResolver;
import io.camunda.connector.agenticai.aiagent.agent.AgentToolsResolverImpl;
import io.camunda.connector.agenticai.aiagent.agent.DocumentHandlingResolver;
import io.camunda.connector.agenticai.aiagent.agent.LocalToolCallExecutor;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallAdmission;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultCompletedAtResolver;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultDocumentExtractor;
import io.camunda.connector.agenticai.aiagent.agent.ToolCallResultsInputBuilder;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceHistoryMapper;
import io.camunda.connector.agenticai.aiagent.agentinstance.AgentInstanceToolMapper;
import io.camunda.connector.agenticai.aiagent.agentinstance.CamundaAgentInstanceClient;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelFactory;
import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationStore;
import io.camunda.connector.agenticai.aiagent.api.lifecycle.AgentLifecycleListener;
import io.camunda.connector.agenticai.aiagent.api.systemprompt.SystemPromptContributor;
import io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeTool;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelRegistry;
import io.camunda.connector.agenticai.aiagent.chatmodel.ChatModelRegistryImpl;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.configuration.AgenticAiNativeProvidersConfiguration;
import io.camunda.connector.agenticai.aiagent.document.DocumentExpander;
import io.camunda.connector.agenticai.aiagent.document.DocumentMarkerCodec;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.lifecycle.AgentLifecycleDispatcher;
import io.camunda.connector.agenticai.aiagent.memory.conversation.ConversationStoreRegistry;
import io.camunda.connector.agenticai.aiagent.memory.conversation.ConversationStoreRegistryImpl;
import io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.AwsAgentCoreConversationStore;
import io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.DefaultBedrockAgentCoreClientFactory;
import io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.mapping.AwsAgentCoreConversationMapper;
import io.camunda.connector.agenticai.aiagent.memory.conversation.document.CamundaDocumentConversationStore;
import io.camunda.connector.agenticai.aiagent.memory.conversation.inprocess.InProcessConversationStore;
import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.proxy.azure.AzureHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.request.V1ToV2ProviderConfigurationMapper;
import io.camunda.connector.agenticai.aiagent.request.V1ToV2ProviderConfigurationMapperImpl;
import io.camunda.connector.agenticai.aiagent.systemprompt.SystemPromptComposer;
import io.camunda.connector.agenticai.aiagent.systemprompt.SystemPromptComposerImpl;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistry;
import io.camunda.connector.agenticai.aiagent.tool.GatewayToolHandlerRegistryImpl;
import io.camunda.connector.agenticai.aiagent.tool.runtime.RuntimeTools;
import io.camunda.connector.agenticai.aiagent.tool.runtime.builtin.LoadDocumentTool;
import io.camunda.connector.agenticai.aiagent.tool.runtime.builtin.ReturnDocumentTool;
import io.camunda.connector.agenticai.common.configuration.AgenticAiCommonAutoConfiguration;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.common.retry.CamundaApiRetry.Sleeper;
import io.camunda.connector.agenticai.tools.schema.AdHocToolsSchemaResolver;
import io.camunda.connector.agenticai.tools.schema.configuration.AgenticAiToolsSchemaAutoConfiguration;
import io.camunda.connector.agenticai.tools.schema.processdefinition.ProcessDefinitionAdHocToolElementsResolver;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.runtime.annotation.ConnectorsObjectMapper;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import io.camunda.connector.runtime.tenant.PhysicalTenantClientSelector;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;
import org.springframework.core.env.Environment;

@AutoConfiguration(
    after = {AgenticAiCommonAutoConfiguration.class, AgenticAiToolsSchemaAutoConfiguration.class})
@ConditionalOnBooleanProperty(value = "camunda.connector.agenticai.enabled", matchIfMissing = true)
@EnableConfigurationProperties(AgenticAiConnectorsConfigurationProperties.class)
@Import(AgenticAiNativeProvidersConfiguration.class)
public class AgenticAiConnectorsAutoConfiguration {

  /**
   * Size limit of the state one lifecycle listener keeps in the agent context, measured as the
   * length of its JSON serialization in UTF-8 bytes.
   */
  private static final int MAX_LIFECYCLE_LISTENER_STATE_BYTES = 4096;

  @Bean
  @ConditionalOnMissingBean
  public AgenticAiRemovedPropertiesWarning agenticAiRemovedPropertiesWarning(
      Environment environment) {
    return new AgenticAiRemovedPropertiesWarning(environment);
  }

  @Bean
  @ConditionalOnMissingBean
  public GatewayToolHandlerRegistry aiAgentGatewayToolHandlerRegistry(
      List<GatewayToolHandler> gatewayToolHandlers) {
    return new GatewayToolHandlerRegistryImpl(gatewayToolHandlers);
  }

  @Bean
  @ConditionalOnMissingBean
  public ToolCallAdmission aiAgentToolCallAdmission(
      DocumentParameterResolver documentParameterResolver) {
    return new ToolCallAdmission(documentParameterResolver);
  }

  @Bean
  @ConditionalOnMissingBean
  public LocalToolCallExecutor aiAgentLocalToolCallExecutor(RuntimeTools runtimeTools) {
    return new LocalToolCallExecutor(runtimeTools);
  }

  @Bean
  @ConditionalOnMissingBean
  public RuntimeTools aiAgentRuntimeTools(
      List<RuntimeTool> runtimeTools,
      @ConnectorsObjectMapper ObjectMapper objectMapper,
      DocumentParameterResolver documentParameterResolver) {
    return new RuntimeTools(runtimeTools, objectMapper, documentParameterResolver);
  }

  @Bean
  @ConditionalOnMissingBean(name = "aiAgentLoadDocumentRuntimeTool")
  public RuntimeTool aiAgentLoadDocumentRuntimeTool() {
    return new LoadDocumentTool();
  }

  @Bean
  @ConditionalOnMissingBean(name = "aiAgentReturnDocumentRuntimeTool")
  public RuntimeTool aiAgentReturnDocumentRuntimeTool() {
    return new ReturnDocumentTool();
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentToolsResolver aiAgentToolsResolver(
      AdHocToolsSchemaResolver toolsSchemaResolver,
      GatewayToolHandlerRegistry gatewayToolHandlers) {
    return new AgentToolsResolverImpl(toolsSchemaResolver, gatewayToolHandlers);
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentInstanceHistoryMapper aiAgentInstanceHistoryMapper(
      GatewayToolHandlerRegistry gatewayToolHandlers) {
    return new AgentInstanceHistoryMapper(gatewayToolHandlers);
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentInstanceToolMapper aiAgentInstanceToolMapper(
      GatewayToolHandlerRegistry gatewayToolHandlers) {
    return new AgentInstanceToolMapper(gatewayToolHandlers);
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentInstanceClient aiAgentInstanceClient(
      PhysicalTenantClientSelector clientSelector,
      AgenticAiConnectorsConfigurationProperties configuration,
      AgentInstanceHistoryMapper historyMapper,
      AgentInstanceToolMapper toolMapper) {
    return new CamundaAgentInstanceClient(
        clientSelector,
        configuration.aiagent().agentInstance().retries(),
        Sleeper.threadSleep(),
        historyMapper,
        toolMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentInitializer aiAgentInitializer(
      AgentToolsResolver toolsResolver,
      GatewayToolHandlerRegistry gatewayToolHandlers,
      AgentInstanceClient agentInstanceClient) {
    return new AgentInitializerImpl(
        toolsResolver,
        gatewayToolHandlers,
        agentInstanceClient,
        new ToolCallResultCompletedAtResolver());
  }

  @Bean
  @ConditionalOnMissingBean
  public AwsSdkHttpProxySupport aiAgentAwsSdkHttpProxySupport(
      AgenticAiHttpProxySupport httpProxySupport) {
    return new AwsSdkHttpProxySupport(httpProxySupport.getProxyConfiguration());
  }

  @Bean
  @ConditionalOnMissingBean
  public AzureHttpProxySupport aiAgentAzureHttpProxySupport(
      AgenticAiHttpProxySupport httpProxySupport) {
    return new AzureHttpProxySupport(httpProxySupport.getProxyConfiguration());
  }

  @Bean
  @ConditionalOnMissingBean
  public GoogleAuthHttpProxySupport aiAgentGoogleAuthHttpProxySupport(
      AgenticAiHttpProxySupport httpProxySupport) {
    return new GoogleAuthHttpProxySupport(httpProxySupport.getProxyConfiguration());
  }

  @Bean
  @ConditionalOnMissingBean
  public InProcessConversationStore aiAgentInProcessConversationStore() {
    return new InProcessConversationStore();
  }

  @Bean
  @ConditionalOnMissingBean
  public CamundaDocumentConversationStore aiAgentCamundaDocumentConversationStore(
      DocumentFactory documentFactory,
      CamundaDocumentStore documentStore,
      PhysicalTenantClientSelector clientSelector,
      @ConnectorsObjectMapper ObjectMapper objectMapper) {
    return new CamundaDocumentConversationStore(
        documentFactory, documentStore, clientSelector, objectMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public AwsAgentCoreConversationMapper aiAgentAwsAgentCoreConversationMapper(
      @ConnectorsObjectMapper ObjectMapper objectMapper) {
    return new AwsAgentCoreConversationMapper(objectMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public AwsAgentCoreConversationStore aiAgentAwsAgentCoreConversationStore(
      AwsAgentCoreConversationMapper conversationMapper,
      AwsSdkHttpProxySupport awsSdkHttpProxySupport) {
    return new AwsAgentCoreConversationStore(
        new DefaultBedrockAgentCoreClientFactory(awsSdkHttpProxySupport), conversationMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public ConversationStoreRegistry aiAgentConversationStoreRegistry(
      List<ConversationStore> conversationStores) {
    return new ConversationStoreRegistryImpl(conversationStores);
  }

  @Bean
  @ConditionalOnMissingBean
  public SystemPromptComposer aiAgentSystemPromptComposer(
      List<SystemPromptContributor> contributors) {
    return new SystemPromptComposerImpl(contributors);
  }

  @Bean
  @ConditionalOnMissingBean
  public ToolCallResultDocumentExtractor aiAgentToolCallResultDocumentExtractor(
      GatewayToolHandlerRegistry gatewayToolHandlers) {
    return new ToolCallResultDocumentExtractor(gatewayToolHandlers);
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentConversationTurnInputComposer aiAgentConversationTurnInputComposer(
      GatewayToolHandlerRegistry gatewayToolHandlers,
      ToolCallResultsInputBuilder toolCallResultsInputBuilder) {
    return new AgentConversationTurnInputComposerImpl(
        gatewayToolHandlers, toolCallResultsInputBuilder);
  }

  @Bean
  @ConditionalOnMissingBean
  public DocumentHandlingResolver aiAgentDocumentHandlingResolver(
      DocumentMarkerCodec documentMarkerCodec,
      ToolCallResultDocumentExtractor toolCallResultDocumentExtractor,
      DocumentExpander documentExpander) {
    return new DocumentHandlingResolver(
        documentMarkerCodec, toolCallResultDocumentExtractor, documentExpander);
  }

  @Bean
  @ConditionalOnMissingBean
  public ToolCallResultsInputBuilder aiAgentToolCallResultsInputBuilder() {
    return new ToolCallResultsInputBuilder();
  }

  @Bean
  @ConditionalOnMissingBean
  public DocumentMarkerCodec aiAgentDocumentMarkerCodec(
      @ConnectorsObjectMapper ObjectMapper objectMapper) {
    return new DocumentMarkerCodec(objectMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public DocumentParameterResolver aiAgentDocumentParameterResolver(
      @ConnectorsObjectMapper ObjectMapper objectMapper) {
    return new DocumentParameterResolver(objectMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  public DocumentExpander aiAgentDocumentExpander(DocumentMarkerCodec documentMarkerCodec) {
    return new DocumentExpander(documentMarkerCodec);
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentResponseHandler aiAgentResponseHandler(
      @ConnectorsObjectMapper ObjectMapper objectMapper,
      GatewayToolHandlerRegistry gatewayToolHandlers,
      DocumentParameterResolver documentParameterResolver) {
    return new AgentResponseHandlerImpl(
        objectMapper, gatewayToolHandlers, documentParameterResolver);
  }

  @Bean
  @ConditionalOnMissingBean
  public ChatModelRegistry aiAgentChatModelRegistry(List<ChatModelFactory> factories) {
    return new ChatModelRegistryImpl(factories);
  }

  @Bean
  @ConditionalOnMissingBean
  public V1ToV2ProviderConfigurationMapper aiAgentV1ToV2ProviderConfigurationMapper(
      AgenticAiConnectorsConfigurationProperties configuration) {
    return new V1ToV2ProviderConfigurationMapperImpl(configuration.aiagent().chatModel());
  }

  /** The time source of the agent request handlers and, when present, of the tracing listener. */
  @Bean
  @ConditionalOnMissingBean
  public Clock aiAgentClock() {
    return Clock.systemUTC();
  }

  @Bean
  @ConditionalOnMissingBean
  public AgentLifecycleDispatcher agentLifecycleDispatcher(
      ObjectProvider<AgentLifecycleListener> listeners,
      @ConnectorsObjectMapper ObjectMapper objectMapper) {
    return new AgentLifecycleDispatcher(
        listeners.orderedStream().toList(), objectMapper, MAX_LIFECYCLE_LISTENER_STATE_BYTES);
  }

  @Bean
  @ConditionalOnMissingBean({
    AgentTaskExecutionContextFactory.class,
    AgentSubProcessExecutionContextFactory.class
  })
  public AgentExecutionContextFactory aiAgentExecutionContextFactory(
      ProcessDefinitionAdHocToolElementsResolver toolElementsResolver,
      V1ToV2ProviderConfigurationMapper v1ProviderConfigurationMapper) {
    return new AgentExecutionContextFactory(toolElementsResolver, v1ProviderConfigurationMapper);
  }

  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnBooleanProperty(
      value = "camunda.connector.agenticai.aiagent.outbound-connector.enabled",
      matchIfMissing = true)
  public AgentTaskRequestHandler aiAgentTaskRequestHandler(
      AgentInitializer agentInitializer,
      ConversationStoreRegistry conversationStoreRegistry,
      AgentConversationTurnInputComposer agentConversationTurnInputComposer,
      ChatModelRegistry chatModelRegistry,
      SystemPromptComposer systemPromptComposer,
      AgentResponseHandler responseHandler,
      AgentInstanceClient agentInstanceClient,
      RuntimeTools runtimeTools,
      ToolCallAdmission toolCallAdmission,
      LocalToolCallExecutor localToolCallExecutor,
      DocumentHandlingResolver documentHandlingResolver,
      AgentLifecycleDispatcher lifecycleDispatcher,
      Clock clock) {
    return new AgentTaskRequestHandler(
        agentInitializer,
        conversationStoreRegistry,
        agentConversationTurnInputComposer,
        chatModelRegistry,
        systemPromptComposer,
        responseHandler,
        agentInstanceClient,
        runtimeTools,
        toolCallAdmission,
        localToolCallExecutor,
        documentHandlingResolver,
        lifecycleDispatcher,
        clock);
  }

  @Bean
  @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
  @ConditionalOnMissingBean
  @ConditionalOnBooleanProperty(
      value = "camunda.connector.agenticai.aiagent.outbound-connector.enabled",
      matchIfMissing = true)
  @SuppressWarnings("deprecation")
  public AgentTaskV1Function aiAgentTaskV1Function(
      AgentTaskExecutionContextFactory executionContextFactory,
      AgentTaskRequestHandler agentRequestHandler) {
    return new AgentTaskV1Function(executionContextFactory, agentRequestHandler);
  }

  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnBooleanProperty(
      value = "camunda.connector.agenticai.aiagent.job-worker.enabled",
      matchIfMissing = true)
  public AgentSubProcessRequestHandler aiAgentSubProcessRequestHandler(
      AgentInitializer agentInitializer,
      ConversationStoreRegistry conversationStoreRegistry,
      AgentConversationTurnInputComposer agentConversationTurnInputComposer,
      ChatModelRegistry chatModelRegistry,
      SystemPromptComposer systemPromptComposer,
      AgentResponseHandler responseHandler,
      AgentInstanceClient agentInstanceClient,
      RuntimeTools runtimeTools,
      ToolCallAdmission toolCallAdmission,
      LocalToolCallExecutor localToolCallExecutor,
      DocumentHandlingResolver documentHandlingResolver,
      AgentLifecycleDispatcher lifecycleDispatcher,
      Clock clock) {
    return new AgentSubProcessRequestHandler(
        agentInitializer,
        conversationStoreRegistry,
        agentConversationTurnInputComposer,
        chatModelRegistry,
        systemPromptComposer,
        responseHandler,
        agentInstanceClient,
        runtimeTools,
        toolCallAdmission,
        localToolCallExecutor,
        documentHandlingResolver,
        lifecycleDispatcher,
        clock);
  }

  @Bean
  @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
  @ConditionalOnMissingBean
  @ConditionalOnBooleanProperty(
      value = "camunda.connector.agenticai.aiagent.job-worker.enabled",
      matchIfMissing = true)
  @SuppressWarnings("deprecation")
  public AgentSubProcessV1Function aiAgentSubProcessV1Function(
      AgentSubProcessExecutionContextFactory executionContextFactory,
      AgentSubProcessRequestHandler agentRequestHandler) {
    return new AgentSubProcessV1Function(executionContextFactory, agentRequestHandler);
  }

  @Bean
  @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
  @ConditionalOnMissingBean
  @ConditionalOnBean(AgentTaskRequestHandler.class)
  @ConditionalOnBooleanProperty(
      value = "camunda.connector.agenticai.aiagent.outbound-connector.enabled",
      matchIfMissing = true)
  public AgentTaskV2Function aiAgentTaskV2Function(
      AgentTaskExecutionContextFactory executionContextFactory,
      AgentTaskRequestHandler agentRequestHandler) {
    return new AgentTaskV2Function(executionContextFactory, agentRequestHandler);
  }

  @Bean
  @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
  @ConditionalOnMissingBean
  @ConditionalOnBean(AgentSubProcessRequestHandler.class)
  @ConditionalOnBooleanProperty(
      value = "camunda.connector.agenticai.aiagent.job-worker.enabled",
      matchIfMissing = true)
  public AgentSubProcessV2Function aiAgentSubProcessV2Function(
      AgentSubProcessExecutionContextFactory executionContextFactory,
      AgentSubProcessRequestHandler agentRequestHandler) {
    return new AgentSubProcessV2Function(executionContextFactory, agentRequestHandler);
  }
}
