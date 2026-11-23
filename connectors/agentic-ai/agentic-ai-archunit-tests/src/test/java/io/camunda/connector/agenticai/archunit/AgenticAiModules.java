/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.archunit;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Arrays;
import java.util.Optional;

/**
 * The Agentic AI Maven modules, the package roots they own, and the means to tell which module a
 * class was loaded from.
 */
enum AgenticAiModules {
  COMMON("agentic-ai-common", "Common", Kind.LIBRARY, "common"),
  MODEL("aiagent-model", "Model", Kind.LIBRARY, "aiagent.model"),
  API("aiagent-api", "Api", Kind.LIBRARY, "aiagent.api"),
  TOOLS_SCHEMA("aiagent-tools-schema", "ToolsSchema", Kind.LIBRARY, "tools.schema"),
  AD_HOC_CONNECTOR(
      "connector-ad-hoc-tools-schema", "AdHocConnector", Kind.CONNECTOR, "adhoctoolsschema"),
  MCP_CLIENT("connector-mcp", "McpClient", Kind.CONNECTOR, "mcp.client"),
  MCP_INTEGRATION("aiagent-mcp-integration", "McpIntegration", Kind.INTEGRATION, "mcp.integration"),
  A2A_CLIENT("connector-a2a", "A2aClient", Kind.CONNECTOR, "a2a.client"),
  A2A_INTEGRATION("aiagent-a2a-integration", "A2aIntegration", Kind.INTEGRATION, "a2a.integration"),
  AI_AGENT("connector-aiagent", "AiAgent", Kind.CONNECTOR, "aiagent"),
  OTEL("aiagent-otel", "Otel", Kind.EXTENSION, "otel");

  /**
   * What a module is: shared code, a connector of its own, the glue between two connectors, or an
   * extension of the AI Agent.
   */
  enum Kind {
    /** Shared code without a connector of its own. */
    LIBRARY,
    /** A connector, shipped in the agentic AI bundle. */
    CONNECTOR,
    /** The glue that lets the AI Agent connector use another connector as a gateway tool. */
    INTEGRATION,
    /** An optional listener of the AI Agent extension points that nothing else depends on. */
    EXTENSION
  }

  static final String ROOT = "io.camunda.connector.agenticai";

  private static final String ARCHIVE_SEPARATOR = "!/";

  private final String artifactId;
  private final String layerName;
  private final Kind kind;
  private final String rootPackage;

  AgenticAiModules(
      final String artifactId, final String layerName, final Kind kind, final String rootPackage) {
    this.artifactId = artifactId;
    this.layerName = layerName;
    this.kind = kind;
    this.rootPackage = rootPackage;
  }

  String artifactId() {
    return artifactId;
  }

  String layerName() {
    return layerName;
  }

  Kind kind() {
    return kind;
  }

  /**
   * Matches the classes in the package root this module owns, without the package roots of the
   * modules nested in it.
   */
  DescribedPredicate<JavaClass> root() {
    final String[] nestedRoots =
        Arrays.stream(values())
            .filter(module -> module.rootPackage.startsWith(rootPackage + "."))
            .map(module -> pkg(module.rootPackage + ".."))
            .toArray(String[]::new);
    return resideInAPackage(pkg(rootPackage + ".."))
        .and(resideOutsideOfPackages(nestedRoots))
        .as("reside in the package root of module " + artifactId);
  }

  /** Matches the classes loaded from this module's build output (directory or jar). */
  DescribedPredicate<JavaClass> loadedFromModule() {
    return DescribedPredicate.describe(
        "are loaded from module " + artifactId,
        javaClass -> moduleOf(javaClass).filter(this::equals).isPresent());
  }

  /**
   * Resolves the module whose build output contains the class: either the reactor output directory
   * {@code <artifactId>/target/classes} or a jar named {@code <artifactId>-<version>.jar}. The
   * version is any string that starts with a digit, so every version scheme is supported.
   */
  static Optional<AgenticAiModules> moduleOf(final JavaClass javaClass) {
    return javaClass
        .getSource()
        .map(source -> source.getUri().toString())
        .flatMap(location ->
            Arrays.stream(values()).filter(module -> module.isLocatedIn(location)).findFirst());
  }

  boolean isLocatedIn(final String location) {
    if (location.contains("/" + artifactId + "/target/classes/")) {
      return true;
    }
    final int archiveEnd = location.indexOf(ARCHIVE_SEPARATOR);
    final String archive = archiveEnd >= 0 ? location.substring(0, archiveEnd) : location;
    final String fileName = archive.substring(archive.lastIndexOf('/') + 1);
    final String prefix = artifactId + "-";
    return fileName.endsWith(".jar")
        && fileName.startsWith(prefix)
        && Character.isDigit(fileName.charAt(prefix.length()));
  }

  static String pkg(final String relativePackage) {
    return ROOT + "." + relativePackage;
  }
}
