/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message.content;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.camunda.connector.api.document.Document;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
  @JsonSubTypes.Type(value = TextContent.class, name = "text"),
  @JsonSubTypes.Type(value = DocumentContent.class, name = "document"),
  @JsonSubTypes.Type(value = ObjectContent.class, name = "object"),
  @JsonSubTypes.Type(value = ReasoningContent.class, name = "reasoning"),
  @JsonSubTypes.Type(value = ProviderContent.class, name = "provider")
})
public sealed interface Content
    permits TextContent, DocumentContent, ObjectContent, ReasoningContent, ProviderContent {

  /**
   * The content blocks of a value, an already-deserialized Java object such as the content of a
   * tool call result or an event: null and blank text give no block, text gives a {@link
   * TextContent}, a document a {@link DocumentContent}, anything else an {@link ObjectContent} that
   * holds the value as it is. The mirror-image lift for raw JSON nodes read from legacy (Camunda
   * 8.9) data lives in {@code AgentContextSchemaMigration#liftLegacyContent}.
   */
  static List<Content> blocksOf(@Nullable Object value) {
    return switch (value) {
      case null -> List.of();
      case String text -> text.isBlank() ? List.of() : List.of(TextContent.textContent(text));
      case Document document -> List.of(DocumentContent.documentContent(document));
      default -> List.of(ObjectContent.objectContent(value));
    };
  }

  Map<String, Object> metadata();
}
