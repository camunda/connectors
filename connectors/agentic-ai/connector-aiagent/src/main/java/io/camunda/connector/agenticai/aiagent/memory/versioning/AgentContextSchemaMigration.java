/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.memory.versioning;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.document.jackson.deserializer.DeserializationUtil;
import java.io.UncheckedIOException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Migrates a persisted {@code agentContext} JSON tree to {@link
 * AgentContext#CURRENT_SCHEMA_VERSION} before it is bound, dispatching by schema version to a named
 * migration step per version gap: unversioned to 1 lifts the flat tool call result content, 1 to 2
 * drops the {@code toolCallError} key of the stored tool call results. Also exposes {@link
 * ToolCallResultUpcaster}, the raw-JSON helpers of both steps, reused by the Camunda document store
 * payload (self-describing with its own {@code schemaVersion}, migrated step by step the same way).
 *
 * <p>Operates on raw {@link JsonNode} trees so the transform runs before object binding.
 */
public final class AgentContextSchemaMigration {

  private static final String FIELD_SCHEMA_VERSION = "schemaVersion";
  private static final String FIELD_CONVERSATION = "conversation";
  private static final String FIELD_MESSAGES = "messages";

  private AgentContextSchemaMigration() {}

  /**
   * Reads an {@code agentContext} JSON tree, migrates it step by step if it was persisted before
   * {@link AgentContext#CURRENT_SCHEMA_VERSION}, stamps the tree's {@code schemaVersion} to current
   * so the migration is idempotent-safe on every later read/write cycle, then binds the (possibly
   * migrated) tree via {@code AgentContext}'s builder deserializer.
   *
   * <p>Shared by the request-field deserializer ({@code VersionedAgentContextDeserializer}) and the
   * backward-compatibility tests, so both exercise the same migration path. Binding via {@code
   * mapper.treeToValue(..., AgentContext.class)} goes through {@code AgentContext}'s own
   * {@code @JsonDeserialize} builder, not back through a field-level deserializer, so this does not
   * recurse.
   */
  public static @Nullable AgentContext migrateAndBindAgentContext(
      @Nullable JsonNode agentContextTree, ObjectMapper mapper) throws JsonProcessingException {
    if (agentContextTree == null || agentContextTree.isNull() || agentContextTree.isMissingNode()) {
      return null;
    }

    if (agentContextTree instanceof ObjectNode agentContextObject) {
      int schemaVersion = schemaVersionOf(agentContextObject);
      rejectIfNewerThanSupported(schemaVersion);

      if (schemaVersion < AgentContext.CURRENT_SCHEMA_VERSION) {
        while (schemaVersion < AgentContext.CURRENT_SCHEMA_VERSION) {
          schemaVersion = migrate(schemaVersion, agentContextObject, mapper);
        }

        // stamps even a missing source version (schemaVersion defaults via @Initializer on the
        // bound record); keeps re-persisted state idempotent-safe on the next read.
        agentContextObject.put(FIELD_SCHEMA_VERSION, AgentContext.CURRENT_SCHEMA_VERSION);
      }
    }

    return mapper.treeToValue(agentContextTree, AgentContext.class);
  }

  /**
   * Dispatches to the migration step for {@code fromVersion}, returning the resulting version. The
   * first step is named after "unversioned" rather than "v0" because {@link
   * AgentContext#UNVERSIONED_SCHEMA_VERSION} means no {@code schemaVersion} field was present at
   * all (pre-8.9 legacy state), not a deliberate schema version.
   */
  private static int migrate(int fromVersion, ObjectNode agentContextObject, ObjectMapper mapper) {
    return switch (fromVersion) {
      case AgentContext.UNVERSIONED_SCHEMA_VERSION ->
          migrateUnversionedToV1(agentContextObject, mapper);
      // 1 to 2 adds AgentContext.features and the kind and rejection of a tool call. Each binds to
      // its empty value when it is missing. The step drops the toolCallError key of the stored
      // tool call results.
      case 1 -> migrateV1ToV2(agentContextObject);
      default ->
          throw new IllegalStateException(
              "No migration registered from schema version %d".formatted(fromVersion));
    };
  }

  /** Lifts legacy flat tool-call-result content into the current structured shape. */
  private static int migrateUnversionedToV1(ObjectNode agentContextObject, ObjectMapper mapper) {
    JsonNode conversation = agentContextObject.get(FIELD_CONVERSATION);
    if (conversation != null
        && conversation.isObject()
        && conversation.hasNonNull(FIELD_MESSAGES)) {
      ToolCallResultUpcaster.upcastMessages(conversation.get(FIELD_MESSAGES), mapper);
    }
    return 1;
  }

  /**
   * Drops the {@code toolCallError} key of the stored tool call results. Version 1 state was
   * written by a runtime without the tool call error flag, so the key holds process data there.
   */
  private static int migrateV1ToV2(ObjectNode agentContextObject) {
    JsonNode conversation = agentContextObject.get(FIELD_CONVERSATION);
    if (conversation != null && conversation.isObject()) {
      ToolCallResultUpcaster.dropToolCallErrors(conversation.get(FIELD_MESSAGES));
    }
    return 2;
  }

  /**
   * Rejects a persisted {@code agentContext} schema version newer than {@link
   * AgentContext#CURRENT_SCHEMA_VERSION}. A rolled-back or older connector runtime reading state
   * written by a newer one must fail loud rather than silently binding a shape it doesn't fully
   * understand and rewriting it under a lower version.
   */
  private static void rejectIfNewerThanSupported(int schemaVersion) {
    if (schemaVersion > AgentContext.CURRENT_SCHEMA_VERSION) {
      throw new IllegalStateException(
          "Persisted conversation schema version %d is newer than the highest version supported by this connector (%d). This state was written by a newer connector version; rolling back to an older connector version is not supported. Upgrade the connector runtime to the version that wrote this state."
              .formatted(schemaVersion, AgentContext.CURRENT_SCHEMA_VERSION));
    }
  }

  private static int schemaVersionOf(JsonNode agentContextTree) {
    return agentContextTree.hasNonNull(FIELD_SCHEMA_VERSION)
        ? agentContextTree.get(FIELD_SCHEMA_VERSION).asInt()
        : AgentContext.UNVERSIONED_SCHEMA_VERSION;
  }

  /**
   * Lifts the old flat tool-call-result {@code content} value into the current structured {@link
   * Content} list shape, and drops the {@code toolCallError} key of version 1 tool call results.
   * Shared by every persisted root that carries tool call results: the in-process {@code
   * agentContext} conversation, the Camunda document store payload and the AWS AgentCore blob.
   */
  public static final class ToolCallResultUpcaster {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolCallResultUpcaster.class);

    private static final String FIELD_RESULTS = "results";
    private static final String FIELD_ID = "id";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_TOOL_CALL_ERROR = "toolCallError";
    private static final String FIELD_CONTENT = "content";
    private static final String FIELD_ROLE = "role";
    private static final String ROLE_TOOL_CALL_RESULT = "tool_call_result";

    private ToolCallResultUpcaster() {}

    /**
     * Upcasts a persisted messages array in place: for each {@code tool_call_result} message, lifts
     * every {@code results[*].content} legacy node into the current {@code List<Content>} shape.
     * Guards defensively against non-array/non-object shapes; a pointer-style conversation
     * (document) has no {@code messages} node and is left untouched by the caller.
     */
    public static void upcastMessages(@Nullable JsonNode messagesNode, ObjectMapper mapper) {
      if (messagesNode == null || !messagesNode.isArray()) {
        return;
      }

      for (JsonNode message : messagesNode) {
        if (message.isObject() && ROLE_TOOL_CALL_RESULT.equals(message.path(FIELD_ROLE).asText())) {
          upcastToolCallResults(message.get(FIELD_RESULTS), mapper);
        }
      }
    }

    /**
     * Drops the {@code toolCallError} key of each result of each {@code tool_call_result} message,
     * in place, and logs each drop with the id and the name of the result but not the value. A
     * runtime without the tool call error flag stored the key as process data, so it must not flag
     * the result.
     */
    public static void dropToolCallErrors(@Nullable JsonNode messagesNode) {
      if (messagesNode == null || !messagesNode.isArray()) {
        return;
      }

      for (JsonNode message : messagesNode) {
        if (message.isObject() && ROLE_TOOL_CALL_RESULT.equals(message.path(FIELD_ROLE).asText())) {
          dropToolCallErrorsOfResults(message.get(FIELD_RESULTS));
        }
      }
    }

    /** Drops the {@code toolCallError} key of each result of a persisted results array in place. */
    public static void dropToolCallErrorsOfResults(@Nullable JsonNode resultsNode) {
      if (resultsNode == null || !resultsNode.isArray()) {
        return;
      }

      for (JsonNode result : resultsNode) {
        if (result instanceof ObjectNode resultObject
            && resultObject.remove(FIELD_TOOL_CALL_ERROR) != null) {
          LOGGER.debug(
              "Dropped the toolCallError value of the stored tool call result '{}' of tool '{}' because a connector version without the tool call error flag stored it",
              resultObject.path(FIELD_ID).asText(),
              resultObject.path(FIELD_NAME).asText());
        }
      }
    }

    /** Upcasts a persisted tool-call-results array in place. */
    private static void upcastToolCallResults(@Nullable JsonNode resultsNode, ObjectMapper mapper) {
      if (resultsNode == null || !resultsNode.isArray()) {
        return;
      }

      for (JsonNode result : resultsNode) {
        if (result instanceof ObjectNode resultObject && resultObject.has(FIELD_CONTENT)) {
          List<Content> lifted = liftLegacyContent(resultObject.get(FIELD_CONTENT), mapper);
          resultObject.set(FIELD_CONTENT, contentListToTree(lifted, mapper));
        }
      }
    }

    /**
     * Renders a {@code List<Content>} back to a JSON tree with each element's {@code type}
     * discriminator included. {@code ObjectMapper#valueToTree} alone is insufficient here: it
     * resolves the serializer from the argument's runtime class, and a bare {@code TextContent}
     * (etc.) instance carries no {@code @JsonTypeInfo} of its own — only the {@link Content}
     * interface does. Writing through an {@link ObjectMapper#writerFor(JavaType)} bound to the
     * declared {@code List<Content>} type forces Jackson to resolve the polymorphic serializer the
     * same way it would for a normal {@code List<Content>}-typed bean property.
     */
    private static JsonNode contentListToTree(List<Content> content, ObjectMapper mapper) {
      try {
        JavaType listOfContentType =
            mapper.getTypeFactory().constructCollectionType(List.class, Content.class);
        return mapper.readTree(mapper.writerFor(listOfContentType).writeValueAsString(content));
      } catch (JsonProcessingException e) {
        throw new UncheckedIOException(e);
      }
    }

    /**
     * Lifts a single legacy {@code content} node into the current {@code List<Content>} shape:
     *
     * <ul>
     *   <li>{@code null}/missing -&gt; {@code []}
     *   <li>blank textual -&gt; {@code []}
     *   <li>non-blank textual -&gt; a single {@link TextContent}
     *   <li>a document reference -&gt; a single {@link DocumentContent}
     *   <li>anything else (object, array — including a legacy gateway {@code List<McpContent>}
     *       whose elements happen to share {@code text}/{@code object}/{@code document} type
     *       discriminators with domain {@link Content} — number, or boolean) -&gt; a single {@link
     *       ObjectContent} wrapping the whole node, opaque and unsplit
     * </ul>
     */
    private static List<Content> liftLegacyContent(@Nullable JsonNode node, ObjectMapper mapper) {
      if (node == null || node.isMissingNode() || node.isNull()) {
        return List.of();
      }

      if (node.isTextual()) {
        String text = node.textValue();
        return (text == null || text.isBlank())
            ? List.of()
            : List.of(TextContent.textContent(text));
      }

      try {
        if (DeserializationUtil.isDocumentReference(node)) {
          Document document = mapper.treeToValue(node, Document.class);
          return List.of(DocumentContent.documentContent(document));
        }

        // anything else (object, array, number, boolean) - wrap as a single opaque content block
        Object value = mapper.treeToValue(node, Object.class);
        return List.of(ObjectContent.objectContent(value));
      } catch (JsonProcessingException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}
