/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.archunit;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.INTERFACES;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Enforces the dependencies of the HTTP proxy support of the AI Agent connector, and that the
 * classes that create vendor HTTP clients use it. These are the {@code ChatModelFactory}
 * implementations, the Bedrock AgentCore, MCP and A2A SDK client factories, and the Entra ID
 * credential and A2A HTTP client factories. The A2A SDK client factory may use the A2A HTTP client
 * factory instead of a proxy support type.
 */
@AnalyzeClasses(packages = AgenticAiModules.ROOT, importOptions = DoNotIncludeTestsOrTestJars.class)
class ProxySupportArchTest {

  private static final String PROXY = AgenticAiModules.pkg("aiagent.proxy..");
  private static final String COMMON = AgenticAiModules.pkg("common..");

  private static final String A2A_HTTP_CLIENT_FACTORY =
      AgenticAiModules.pkg("a2a.client.common.sdk.http.A2aHttpClientFactory");

  private static final DescribedPredicate<JavaClass> VENDOR_CLIENT_FACTORIES =
      implementationsOf(AgenticAiModules.pkg("aiagent.api.chatmodel.ChatModelFactory"))
          .or(
              implementationsOf(
                  AgenticAiModules.pkg(
                      "aiagent.memory.conversation.awsagentcore.AwsAgentCoreConversationStore"
                          + "$BedrockAgentCoreClientFactory")))
          .or(implementationsOf(AgenticAiModules.pkg("mcp.client.McpClientFactory")))
          .or(implementationsOf(AgenticAiModules.pkg("a2a.client.common.sdk.A2aSdkClientFactory")))
          .or(
              assignableTo(
                  AgenticAiModules.pkg(
                      "aiagent.chatmodel.provider.azure.EntraIdTokenCredentialFactory")))
          .or(assignableTo(A2A_HTTP_CLIENT_FACTORY));

  private static final DescribedPredicate<JavaClass> PROXY_SUPPORT =
      assignableTo(
              AgenticAiModules.pkg(
                  "aiagent.chatmodel.provider.langchain4j.ChatModelHttpProxySupport"))
          .or(assignableTo(AgenticAiModules.pkg("aiagent.proxy.aws.AwsSdkHttpProxySupport")))
          .or(assignableTo(AgenticAiModules.pkg("aiagent.proxy.azure.AzureHttpProxySupport")))
          .or(assignableTo(AgenticAiModules.pkg("common.http.AgenticAiHttpProxySupport")))
          .or(
              assignableTo(
                  "io.camunda.connector.http.client.client.jdk.proxy.JdkHttpClientProxyConfigurator"))
          .or(assignableTo(A2A_HTTP_CLIENT_FACTORY))
          .as("proxy support types");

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
  static final ArchRule VENDOR_CLIENT_FACTORIES_USE_PROXY_SUPPORT =
      classes()
          .that(VENDOR_CLIENT_FACTORIES)
          .should()
          .dependOnClassesThat(PROXY_SUPPORT)
          .allowEmptyShould(false)
          .as("vendor client factories should use a proxy support type")
          .because(
              "a factory that creates an HTTP client MUST apply the proxy support, otherwise its"
                  + " requests ignore the CONNECTORS_HTTP_PROXY_* and CONNECTORS_HTTPS_PROXY_*"
                  + " settings");

  private static DescribedPredicate<JavaClass> implementationsOf(final String type) {
    return assignableTo(type).and(DescribedPredicate.not(INTERFACES));
  }
}
