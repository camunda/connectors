/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.agentcore.codeinterpreter;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeJars;
import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeTests;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Checks the architecture of the module. The module never depends on the Agentic AI modules. Inside
 * the module, the packages of the target layout depend on each other in one direction only. Every
 * package under {@code io.camunda.connector.aws.agentcore.codeinterpreter} except {@code oneshot}
 * is null-marked. The classes under {@code io.camunda.connector.aws.bedrock.codeinterpreter} are
 * only checked for the dependency on the Agentic AI modules.
 */
@AnalyzeClasses(
    packages = {
      CodeInterpreterArchTest.LEGACY_ROOT,
      CodeInterpreterArchTest.ROOT,
    },
    importOptions = {DoNotIncludeTests.class, DoNotIncludeJars.class})
class CodeInterpreterArchTest {

  static final String LEGACY_ROOT = "io.camunda.connector.aws.bedrock.codeinterpreter";
  static final String ROOT = "io.camunda.connector.aws.agentcore.codeinterpreter";

  private static final String NULL_MARKED = "org.jspecify.annotations.NullMarked";

  @ArchTest
  static final ArchRule NO_DEPENDENCY_ON_AGENTIC_AI =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("io.camunda.connector.agenticai..")
          .because("the module is usable without the Agentic AI modules");

  @ArchTest
  static final ArchRule PACKAGES_DEPEND_IN_ONE_DIRECTION =
      layeredArchitecture()
          .consideringOnlyDependenciesInLayers()
          .withOptionalLayers(true)
          .layer("Root")
          .definedBy(resideInAPackage(ROOT))
          .layer("Model")
          .definedBy(ROOT + ".model..")
          .layer("Oneshot")
          .definedBy(ROOT + ".oneshot..")
          .layer("Sandbox")
          .definedBy(ROOT + ".sandbox..")
          .whereLayer("Root")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("Model")
          .mayNotAccessAnyLayer()
          .whereLayer("Oneshot")
          .mayOnlyAccessLayers("Model")
          .whereLayer("Sandbox")
          .mayOnlyAccessLayers("Model")
          .ensureAllClassesAreContainedInArchitectureIgnoring(LEGACY_ROOT + "..")
          .because("model is the base, and oneshot and sandbox do not know each other");

  @ArchTest
  static final ArchRule PACKAGES_EXCEPT_ONESHOT_ARE_NULL_MARKED =
      classes()
          .that()
          .resideInAPackage(ROOT + "..")
          .and()
          .resideOutsideOfPackage(ROOT + ".oneshot..")
          .should(resideInANullMarkedPackage())
          .allowEmptyShould(true)
          .because(
              "NullAway checks only null-marked code, and @NullMarked does not apply to subpackages");

  private static ArchCondition<JavaClass> resideInANullMarkedPackage() {
    return new ArchCondition<>("reside in a package annotated with @NullMarked") {
      private final Set<String> reportedPackages = new HashSet<>();

      @Override
      public void init(final Collection<JavaClass> allObjectsToTest) {
        reportedPackages.clear();
      }

      @Override
      public void check(final JavaClass javaClass, final ConditionEvents events) {
        final var javaPackage = javaClass.getPackage();
        if (!javaPackage.isAnnotatedWith(NULL_MARKED)
            && reportedPackages.add(javaPackage.getName())) {
          events.add(
              SimpleConditionEvent.violated(
                  javaClass,
                  "Package "
                      + javaPackage.getName()
                      + " has no package-info annotated with @NullMarked"));
        }
      }
    };
  }
}
