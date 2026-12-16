/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Refreshes the pinned PagerDuty REST API v2 OpenAPI spec that {@link GenerateElementTemplate}
 * reads.
 *
 * <p>PagerDuty's published spec is about 2.8 MB with 473 operations. This keeps only the curated
 * operations and the components they reference, unchanged, and writes them as pretty-printed JSON,
 * so a refresh shows a readable diff of what changed for the connector.
 *
 * <p>Run manually, then regenerate the template and review both diffs: {@code mvn -pl
 * connectors/pagerduty test-compile exec:java
 * -Dexec.mainClass=io.camunda.connector.pagerduty.RefreshOpenApiSpec -Dexec.classpathScope=test}
 */
public class RefreshOpenApiSpec {

  static final URI SPEC_URL =
      URI.create(
          "https://raw.githubusercontent.com/PagerDuty/api-schema/main/reference/REST/openapiv3.json");

  private static final ObjectMapper MAPPER = new ObjectMapper();

  public static void main(String[] args) throws Exception {
    JsonNode spec;
    try (HttpClient client =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()) {
      HttpResponse<InputStream> response =
          client.send(
              HttpRequest.newBuilder(SPEC_URL).GET().build(),
              HttpResponse.BodyHandlers.ofInputStream());
      // Check the status inside the try, so an error response's body is closed too.
      try (InputStream body = response.body()) {
        if (response.statusCode() != 200) {
          throw new IllegalStateException(
              "GET " + SPEC_URL + " returned HTTP " + response.statusCode());
        }
        spec = MAPPER.readTree(body);
      }
    }

    ObjectNode trimmed = trim(spec);
    Set<String> missing = new HashSet<>(GenerateElementTemplate.OPERATION_IDS);
    for (JsonNode path : trimmed.path("paths")) {
      for (JsonNode operation : path) {
        missing.remove(operation.path("operationId").asText());
      }
    }
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "The published spec no longer has the operations " + missing + ": update OPERATIONS");
    }

    Path outputPath = GenerateElementTemplate.specPath();
    Files.writeString(
        outputPath, GenerateElementTemplate.prettyPrinter(MAPPER).writeValueAsString(trimmed));
    System.out.println("Wrote " + outputPath);
  }

  /**
   * Keeps {@code openapi}, {@code info}, {@code servers}, the global {@code security}, the curated
   * operations, and every component they reference directly or transitively, plus the security
   * schemes that a kept security requirement names.
   */
  static ObjectNode trim(JsonNode spec) {
    ObjectNode trimmed = MAPPER.createObjectNode();
    for (String member : new String[] {"openapi", "info", "servers", "security"}) {
      if (spec.has(member)) {
        trimmed.set(member, spec.get(member));
      }
    }

    ObjectNode paths = trimmed.putObject("paths");
    for (Map.Entry<String, JsonNode> path : spec.path("paths").properties()) {
      ObjectNode keptPath = MAPPER.createObjectNode();
      for (Map.Entry<String, JsonNode> member : path.getValue().properties()) {
        String operationId = member.getValue().path("operationId").asText(null);
        if (operationId != null && GenerateElementTemplate.OPERATION_IDS.contains(operationId)) {
          keptPath.set(member.getKey(), member.getValue());
        }
      }
      if (!keptPath.isEmpty()) {
        if (path.getValue().has("parameters")) {
          keptPath.set("parameters", path.getValue().get("parameters"));
        }
        paths.set(path.getKey(), keptPath);
      }
    }

    Set<String> referenced = referencedComponents(spec, paths);
    Set<String> schemes = securitySchemes(trimmed);
    ObjectNode components = trimmed.putObject("components");
    for (Map.Entry<String, JsonNode> type : spec.path("components").properties()) {
      ObjectNode keptType = MAPPER.createObjectNode();
      for (Map.Entry<String, JsonNode> component : type.getValue().properties()) {
        String ref = "#/components/" + escape(type.getKey()) + "/" + escape(component.getKey());
        if (referenced.contains(ref)
            || ("securitySchemes".equals(type.getKey()) && schemes.contains(component.getKey()))) {
          keptType.set(component.getKey(), component.getValue());
        }
      }
      if (!keptType.isEmpty()) {
        components.set(type.getKey(), keptType);
      }
    }
    return trimmed;
  }

  /** The schemes named by the global security requirements and those of the kept operations. */
  private static Set<String> securitySchemes(JsonNode trimmed) {
    Set<String> schemes = new HashSet<>();
    trimmed
        .path("security")
        .forEach(requirement -> requirement.fieldNames().forEachRemaining(schemes::add));
    for (JsonNode path : trimmed.path("paths")) {
      for (JsonNode operation : path) {
        operation
            .path("security")
            .forEach(requirement -> requirement.fieldNames().forEachRemaining(schemes::add));
      }
    }
    return schemes;
  }

  private static Set<String> referencedComponents(JsonNode spec, JsonNode root) {
    Set<String> referenced = new HashSet<>();
    Deque<JsonNode> pending = new ArrayDeque<>();
    pending.push(root);
    while (!pending.isEmpty()) {
      for (JsonNode ref : pending.pop().findValues("$ref")) {
        String target = ref.asText();
        if (!target.startsWith("#/components/")) {
          throw new IllegalStateException("Unsupported reference " + target);
        }
        if (spec.at(JsonPointer.compile(target.substring(1))).isMissingNode()) {
          throw new IllegalStateException("Unresolved reference " + target);
        }
        // A reference into a component, such as #/components/schemas/Tag/allOf/0, keeps the
        // whole component that owns it, so the trimmed spec has no dangling references.
        String owner = ownerOf(target);
        if (referenced.add(owner)) {
          pending.push(spec.at(JsonPointer.compile(owner.substring(1))));
        }
      }
    }
    return referenced;
  }

  /** The component a reference points into: {@code #/components/<type>/<name>}. */
  static String ownerOf(String reference) {
    String[] segments = reference.split("/", 5);
    return String.join("/", segments[0], segments[1], segments[2], segments[3]);
  }

  private static String escape(String referenceToken) {
    return referenceToken.replace("~", "~0").replace("/", "~1");
  }
}
