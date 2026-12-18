/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import io.camunda.connector.agenticai.aiagent.api.conversation.ConversationSnapshot;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.message.Message;
import io.camunda.connector.agenticai.aiagent.model.message.ToolCallResultMessage;
import io.camunda.connector.agenticai.aiagent.model.message.UserMessage;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the documents of a window that are not in their store. A model call that failed on one
 * missing document uses it to find all of them, so that one more model call is enough.
 */
public final class UnavailableDocumentProbe {

  private UnavailableDocumentProbe() {}

  /**
   * The ids of the documents of {@code snapshot} whose content is sent and is missing: {@code
   * failedId} and every other document whose content the store does not serve. It opens the content
   * of each of the other documents once and closes it at once.
   *
   * @param snapshot the snapshot of the model call that failed, as the expansion made it
   * @param failedId the document that the model call failed on
   * @throws RuntimeException the failure of a probe that is not a missing document; nothing is
   *     found then
   */
  public static Set<AgentDocumentId> find(ConversationSnapshot snapshot, AgentDocumentId failedId) {
    final var toProbe = new LinkedHashMap<AgentDocumentId, UnavailableAwareDocument>();
    for (final var message : snapshot.messages()) {
      for (final var content : contentOf(message)) {
        if (content instanceof DocumentContent documentContent
            && documentContent.document() instanceof UnavailableAwareDocument document
            && !failedId.equals(document.id())) {
          toProbe.putIfAbsent(document.id(), document);
        }
      }
    }
    final var unavailable = new LinkedHashSet<AgentDocumentId>();
    unavailable.add(failedId);
    for (final var document : toProbe.values()) {
      try {
        document.probe();
      } catch (AgentDocumentUnavailableException e) {
        unavailable.add(document.id());
      }
    }
    return unavailable;
  }

  private static List<Content> contentOf(Message message) {
    return switch (message) {
      case UserMessage userMessage -> userMessage.content();
      case ToolCallResultMessage resultMessage ->
          resultMessage.results().stream().flatMap(result -> result.content().stream()).toList();
      default -> List.of();
    };
  }
}
