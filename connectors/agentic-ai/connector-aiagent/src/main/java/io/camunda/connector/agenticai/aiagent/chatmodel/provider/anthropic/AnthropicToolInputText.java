/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import com.anthropic.core.JsonString;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RawMessageStreamEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects the text of the streamed tool inputs. The vendor accumulator replaces an input that is
 * not a JSON object with an empty object. {@link #apply} gives each input that has text, other than
 * blank text, back as that text in a {@link JsonString}, so that {@link
 * AnthropicMessageResponseConverter} reads it as the JSON arguments of the call.
 */
final class AnthropicToolInputText {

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
    final Map<String, String> inputTexts = new HashMap<>();
    toolUseIds.forEach((index, id) -> {
      final var text = texts.get(index);
      if (text != null && !text.toString().isBlank()) {
        inputTexts.put(id, text.toString());
      }
    });
    if (inputTexts.isEmpty()) {
      return message;
    }
    final List<ContentBlock> content =
        message.content().stream()
            .map(block ->
                block
                    .toolUse()
                    .filter(toolUse -> inputTexts.containsKey(toolUse.id()))
                    .map(toolUse ->
                        ContentBlock.ofToolUse(
                            toolUse.toBuilder()
                                .input(JsonString.of(inputTexts.get(toolUse.id())))
                                .build()))
                    .orElse(block))
            .toList();
    return message.toBuilder().content(content).build();
  }
}
