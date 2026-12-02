/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import com.anthropic.core.JsonString;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects the text of the streamed tool inputs. The vendor accumulator replaces an input that is
 * not a JSON object with an empty object. {@link #apply} gives such an input back as the text that
 * the model sent, so that {@link AnthropicMessageResponseConverter} can reject the call.
 */
final class AnthropicToolInputText {

  private static final ObjectMapper MAPPER = ObjectMappers.jsonMapper();

  private final Map<Long, String> toolUseIds = new HashMap<>();
  private final Map<Long, StringBuilder> texts = new HashMap<>();

  void observe(RawMessageStreamEvent event) {
    event
        .contentBlockStart()
        .ifPresent(start ->
            start
                .contentBlock()
                .toolUse()
                .ifPresent(toolUse -> toolUseIds.put(start.index(), toolUse.id())));
    event
        .contentBlockDelta()
        .ifPresent(delta ->
            delta
                .delta()
                .inputJson()
                .ifPresent(json ->
                    texts
                        .computeIfAbsent(delta.index(), index -> new StringBuilder())
                        .append(json.partialJson())));
  }

  Message apply(Message message) {
    final Map<String, String> invalidTexts = new HashMap<>();
    toolUseIds.forEach((index, id) -> {
      final var text = texts.get(index);
      if (text != null && !isBlankOrJsonObject(text.toString())) {
        invalidTexts.put(id, text.toString());
      }
    });
    if (invalidTexts.isEmpty()) {
      return message;
    }
    final List<ContentBlock> content =
        message.content().stream()
            .map(block ->
                block
                    .toolUse()
                    .filter(toolUse -> invalidTexts.containsKey(toolUse.id()))
                    .map(toolUse ->
                        ContentBlock.ofToolUse(
                            toolUse.toBuilder()
                                .input(JsonString.of(invalidTexts.get(toolUse.id())))
                                .build()))
                    .orElse(block))
            .toList();
    return message.toBuilder().content(content).build();
  }

  private static boolean isBlankOrJsonObject(String text) {
    if (text.isBlank()) {
      return true;
    }
    try {
      MAPPER.readValue(text, new TypeReference<Map<String, Object>>() {});
      return true;
    } catch (JsonProcessingException e) {
      return false;
    }
  }
}
