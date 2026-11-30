/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.document;

import io.camunda.connector.api.document.Document;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Stateless utility that recursively walks an arbitrary content tree and collects {@link Document}
 * instances. Handles {@link Document}, {@link Map}, {@link Collection}, and {@code Object[]}; all
 * other types are skipped.
 *
 * <p>The agent uses it only for agent instances without the {@code documents} feature. An instance
 * with the feature finds the documents of a result the way it renders them as handles for the
 * model, at any depth and also inside typed records.
 *
 * <p>Used as the default extraction strategy by {@link
 * io.camunda.connector.agenticai.aiagent.api.tool.GatewayToolHandler#extractDocuments} and as the
 * fallback in {@code ToolCallResultDocumentExtractor} for tool call results not managed by any
 * gateway handler. Public on purpose so that gateway handler implementations whose typed content
 * wraps raw user-generated subtrees (e.g. arbitrary maps from a downstream system) can delegate to
 * it for those subtrees.
 */
public final class ContentTreeDocumentWalker {

  private ContentTreeDocumentWalker() {}

  /**
   * Collects the documents in the content tree, in the order the walk finds them.
   *
   * @param content the root of the content tree, or {@code null}
   * @return the documents in the tree, or an empty list when the content is {@code null} or holds
   *     no document
   */
  public static List<Document> extractDocumentsFromContent(@Nullable Object content) {
    if (content == null) {
      return List.of();
    }

    final var documents = new ArrayList<Document>();
    collectDocuments(content, documents);
    return documents;
  }

  private static void collectDocuments(Object node, List<Document> documents) {
    if (node == null) {
      return;
    }

    switch (node) {
      case Document document -> documents.add(document);
      case Map<?, ?> map -> map.values().forEach(value -> collectDocuments(value, documents));
      case Collection<?> collection ->
          collection.forEach(element -> collectDocuments(element, documents));
      case Object[] array -> {
        for (Object element : array) {
          collectDocuments(element, documents);
        }
      }
      default -> {
        // scalars and other types - nothing to extract
      }
    }
  }
}
