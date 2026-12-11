/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.archunit;

import static com.tngtech.archunit.lang.SimpleConditionEvent.violated;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Keeps the context of a runtime tool free of the conversation: no member of {@code
 * RuntimeToolContext} and {@code RuntimeToolDocuments}, and no member of a type that such a member
 * returns, returns the agent context, the execution context or the agent configuration. The rule is
 * limited to these three types: the gateway tool SPI in the same package takes the agent context.
 */
@AnalyzeClasses(packages = AgenticAiModules.ROOT, importOptions = DoNotIncludeTestsOrTestJars.class)
class RuntimeToolContextArchTest {

  private static final Set<String> NOT_FOR_A_RUNTIME_TOOL =
      Set.of(
          AgenticAiModules.pkg("aiagent.model.AgentContext"),
          AgenticAiModules.pkg("aiagent.model.AgentExecutionContext"),
          AgenticAiModules.pkg("aiagent.model.AgentConfiguration"));

  @ArchTest
  static final ArchRule THE_CONTEXT_OF_A_RUNTIME_TOOL_RETURNS_NO_AGENT_CONTEXT_OR_CONFIGURATION =
      classes()
          .that()
          .haveFullyQualifiedName(AgenticAiModules.pkg("aiagent.api.tool.RuntimeToolContext"))
          .or()
          .haveFullyQualifiedName(AgenticAiModules.pkg("aiagent.api.tool.RuntimeToolDocuments"))
          .should(reachNoneOfTheNotForARuntimeToolTypes())
          .because(
              "the persisted agent context holds the conversation, and a tool must not be bound to"
                  + " the shape of the agent context or of the job input");

  private static ArchCondition<JavaClass> reachNoneOfTheNotForARuntimeToolTypes() {
    return new ArchCondition<>(
        "return, directly or through the types they return, none of the "
            + "agent context, the execution context and the agent configuration") {
      @Override
      public void check(JavaClass root, ConditionEvents events) {
        final var visited = new HashSet<JavaClass>();
        final var pending = new ArrayDeque<JavaClass>();
        pending.add(root);
        while (!pending.isEmpty()) {
          final var type = pending.poll();
          if (!visited.add(type)) {
            continue;
          }
          for (final var method : type.getAllMethods()) {
            for (final var returned : method.getReturnType().getAllInvolvedRawTypes()) {
              if (NOT_FOR_A_RUNTIME_TOOL.contains(returned.getFullName())) {
                events.add(
                    violated(
                        method,
                        "%s returns %s, reached from %s"
                            .formatted(method.getFullName(), returned.getName(), root.getName())));
              } else if (returned.getPackageName().startsWith(AgenticAiModules.ROOT)) {
                pending.add(returned);
              }
            }
          }
        }
      }
    };
  }
}
