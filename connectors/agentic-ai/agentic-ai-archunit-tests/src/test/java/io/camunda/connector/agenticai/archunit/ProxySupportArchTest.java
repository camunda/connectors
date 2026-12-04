/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.archunit;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.INTERFACES;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import io.camunda.connector.agenticai.a2a.client.common.sdk.A2aSdkClientFactory;
import io.camunda.connector.agenticai.a2a.client.common.sdk.http.A2aHttpClientFactory;
import io.camunda.connector.agenticai.aiagent.api.chatmodel.ChatModelFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.ChatModelHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.memory.conversation.awsagentcore.AwsAgentCoreConversationStore.BedrockAgentCoreClientFactory;
import io.camunda.connector.agenticai.aiagent.proxy.aws.AwsSdkHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.proxy.azure.AzureHttpProxySupport;
import io.camunda.connector.agenticai.aiagent.proxy.google.GoogleAuthHttpProxySupport;
import io.camunda.connector.agenticai.common.http.AgenticAiHttpProxySupport;
import io.camunda.connector.agenticai.mcp.client.McpClientFactory;
import java.net.http.HttpClient;

/**
 * Enforces the dependencies of the HTTP proxy support of the AI Agent connector, and that the
 * classes that create vendor HTTP clients use it. These are the {@code ChatModelFactory}
 * implementations, the Bedrock AgentCore, MCP and A2A SDK client factories, and the Entra ID
 * credential and A2A HTTP client factories. The A2A SDK client factory may use the A2A HTTP client
 * factory instead of a proxy support type. Any other class outside the proxy support classes that
 * calls {@code HttpClient.newBuilder()}, constructs an {@code OkHttpClient.Builder} or calls {@code
 * ManagedChannelBuilder.forTarget} or {@code forAddress} must use a proxy support type too. No
 * class calls a google-auth credentials method that creates credentials with the default HTTP
 * transport, which ignores the proxy settings: {@code fromStream} without an {@code
 * HttpTransportFactory} and {@code getApplicationDefault()}.
 */
@AnalyzeClasses(packages = AgenticAiModules.ROOT, importOptions = DoNotIncludeTestsOrTestJars.class)
class ProxySupportArchTest {

  private static final String PROXY = AgenticAiModules.pkg("aiagent.proxy..");
  private static final String COMMON = AgenticAiModules.pkg("common..");

  private static final String JDK_HTTP_CLIENT_PROXY_CONFIGURATOR =
      "io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator";

  private static final String OKHTTP_CLIENT_BUILDER = "okhttp3.OkHttpClient$Builder";

  private static final String GRPC_CHANNEL_BUILDER = "io.grpc.ManagedChannelBuilder";

  private static final String GOOGLE_AUTH_OAUTH2_PACKAGE = "com.google.auth.oauth2.";

  private static final String PROXY_SUPPORT_TYPES =
      "ChatModelHttpProxySupport, AwsSdkHttpProxySupport, AzureHttpProxySupport,"
          + " GoogleAuthHttpProxySupport, AgenticAiHttpProxySupport or"
          + " JdkHttpClientProxyConfigurator";

  private static final DescribedPredicate<JavaClass> PROXY_SUPPORT =
      assignableTo(ChatModelHttpProxySupport.class)
          .or(assignableTo(AwsSdkHttpProxySupport.class))
          .or(assignableTo(AzureHttpProxySupport.class))
          .or(assignableTo(GoogleAuthHttpProxySupport.class))
          .or(assignableTo(AgenticAiHttpProxySupport.class))
          .or(assignableTo(JDK_HTTP_CLIENT_PROXY_CONFIGURATOR));

  private static final DescribedPredicate<JavaClass> CREATES_HTTP_CLIENT_BUILDER =
      new DescribedPredicate<>("create a JDK or OkHttp client builder") {
        @Override
        public boolean test(final JavaClass javaClass) {
          return javaClass.getMethodCallsFromSelf().stream().anyMatch(this::isJdkNewBuilder)
              || javaClass.getConstructorCallsFromSelf().stream()
                  .anyMatch(this::isOkHttpBuilderConstructor);
        }

        private boolean isJdkNewBuilder(final JavaMethodCall call) {
          return call.getTargetOwner().isEquivalentTo(HttpClient.class)
              && call.getName().equals("newBuilder");
        }

        private boolean isOkHttpBuilderConstructor(final JavaConstructorCall call) {
          return call.getTargetOwner().getName().equals(OKHTTP_CLIENT_BUILDER);
        }
      };

  private static final DescribedPredicate<JavaClass> CREATES_GRPC_CHANNEL_BUILDER =
      new DescribedPredicate<>("create a gRPC channel builder") {
        @Override
        public boolean test(final JavaClass javaClass) {
          return javaClass.getMethodCallsFromSelf().stream()
              .anyMatch(call ->
                  call.getTargetOwner().getName().equals(GRPC_CHANNEL_BUILDER)
                      && (call.getName().equals("forTarget")
                          || call.getName().equals("forAddress")));
        }
      };

  private static final DescribedPredicate<JavaMethodCall>
      CREATES_CREDENTIALS_WITH_DEFAULT_TRANSPORT =
          new DescribedPredicate<>(
              "create google-auth credentials with the default HTTP transport") {
            @Override
            public boolean test(final JavaMethodCall call) {
              return call.getTargetOwner().getName().startsWith(GOOGLE_AUTH_OAUTH2_PACKAGE)
                  && ((call.getName().equals("fromStream")
                          && call.getTarget().getRawParameterTypes().size() == 1)
                      || (call.getName().equals("getApplicationDefault")
                          && call.getTarget().getRawParameterTypes().isEmpty()));
            }
          };

  @ArchTest
  static final ArchRule PROXY_SUPPORT_DEPENDS_ONLY_ON_COMMON =
      classes()
          .that()
          .resideInAPackage(PROXY)
          .should()
          .onlyDependOnClassesThat(
              resideOutsideOfPackage(AgenticAiModules.ROOT + "..")
                  .or(resideInAnyPackage(PROXY, COMMON)))
          .because(
              "the HTTP proxy support is shared by the chat model providers and conversation stores"
                  + " and moves along with them when they are extracted into their own modules");

  @ArchTest
  static final ArchRule HTTP_CLIENT_BUILDERS_ARE_CREATED_WITH_PROXY_SUPPORT =
      classes()
          .that(
              resideOutsideOfPackage(PROXY)
                  .and(not(equivalentTo(AgenticAiHttpProxySupport.class)))
                  .and(not(equivalentTo(ChatModelHttpProxySupport.class)))
                  .and(CREATES_HTTP_CLIENT_BUILDER))
          .should()
          .accessClassesThat(PROXY_SUPPORT)
          .allowEmptyShould(false)
          .as(
              "classes that create a JDK or OkHttp client builder should call or access "
                  + PROXY_SUPPORT_TYPES)
          .because(
              "a client builder created outside the proxy support MUST apply it, otherwise its"
                  + " requests ignore the CONNECTOR_HTTP_PROXY_* and CONNECTOR_HTTPS_PROXY_*"
                  + " settings");

  @ArchTest
  static final ArchRule GRPC_CHANNEL_BUILDERS_ARE_CREATED_WITH_PROXY_SUPPORT =
      classes()
          .that(resideOutsideOfPackage(PROXY).and(CREATES_GRPC_CHANNEL_BUILDER))
          .should()
          .accessClassesThat(PROXY_SUPPORT)
          .allowEmptyShould(false)
          .as(
              "classes that create a gRPC channel builder should call or access "
                  + PROXY_SUPPORT_TYPES)
          .because(
              "a gRPC channel created outside the proxy support MUST apply it, otherwise its"
                  + " requests ignore the CONNECTOR_HTTP_PROXY_* and CONNECTOR_HTTPS_PROXY_*"
                  + " settings");

  @ArchTest
  static final ArchRule NO_GOOGLE_AUTH_CREDENTIALS_FROM_DEFAULT_TRANSPORT_FACTORIES =
      noClasses()
          .should()
          .callMethodWhere(CREATES_CREDENTIALS_WITH_DEFAULT_TRANSPORT)
          .because(
              "credentials created without an HttpTransportFactory fetch their tokens over a"
                  + " transport that ignores the CONNECTOR_HTTP_PROXY_* and CONNECTOR_HTTPS_PROXY_*"
                  + " settings, pass GoogleAuthHttpProxySupport#httpTransportFactory instead");

  @ArchTest
  static final ArchRule CHAT_MODEL_FACTORIES_USE_PROXY_SUPPORT =
      usesProxySupport(ChatModelFactory.class, "chat model factories", PROXY_SUPPORT);

  @ArchTest
  static final ArchRule AGENT_CORE_CLIENT_FACTORIES_USE_PROXY_SUPPORT =
      usesProxySupport(
          BedrockAgentCoreClientFactory.class, "Bedrock AgentCore client factories", PROXY_SUPPORT);

  @ArchTest
  static final ArchRule MCP_CLIENT_FACTORIES_USE_PROXY_SUPPORT =
      usesProxySupport(McpClientFactory.class, "MCP client factories", PROXY_SUPPORT);

  @ArchTest
  static final ArchRule A2A_SDK_CLIENT_FACTORIES_USE_PROXY_SUPPORT =
      usesProxySupport(
          A2aSdkClientFactory.class,
          "A2A SDK client factories",
          PROXY_SUPPORT.or(assignableTo(A2aHttpClientFactory.class)),
          PROXY_SUPPORT_TYPES + " or A2aHttpClientFactory");

  @ArchTest
  static final ArchRule ENTRA_ID_CREDENTIAL_FACTORY_USE_PROXY_SUPPORT =
      usesProxySupport(
          EntraIdTokenCredentialFactory.class, "the Entra ID credential factory", PROXY_SUPPORT);

  @ArchTest
  static final ArchRule A2A_HTTP_CLIENT_FACTORY_USE_PROXY_SUPPORT =
      usesProxySupport(A2aHttpClientFactory.class, "the A2A HTTP client factory", PROXY_SUPPORT);

  private static ArchRule usesProxySupport(
      final Class<?> factoryType,
      final String description,
      final DescribedPredicate<JavaClass> proxySupport) {
    return usesProxySupport(factoryType, description, proxySupport, PROXY_SUPPORT_TYPES);
  }

  private static ArchRule usesProxySupport(
      final Class<?> factoryType,
      final String description,
      final DescribedPredicate<JavaClass> proxySupport,
      final String acceptedTypes) {
    return classes()
        .that(assignableTo(factoryType).and(not(INTERFACES)))
        .should()
        .accessClassesThat(proxySupport)
        .allowEmptyShould(false)
        .as(description + " should call or access " + acceptedTypes)
        .because(
            "a factory that creates an HTTP client MUST apply the proxy support, otherwise its"
                + " requests ignore the CONNECTOR_HTTP_PROXY_* and CONNECTOR_HTTPS_PROXY_*"
                + " settings");
  }
}
