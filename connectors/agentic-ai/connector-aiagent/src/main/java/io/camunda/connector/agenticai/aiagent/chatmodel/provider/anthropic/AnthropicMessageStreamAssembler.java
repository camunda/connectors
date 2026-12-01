/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.ToolCallArguments;
import java.util.HashMap;
import java.util.Map;

@FunctionalInterface
public interface AnthropicMessageStreamAssembler {

  Message assemble(StreamResponse<RawMessageStreamEvent> stream);

  /**
   * Default implementation, backed by the vendor SDK's {@link MessageAccumulator}. The SDK replaces
   * a tool-use input that does not parse with an empty object. This implementation records the
   * {@code input_json_delta} text of each tool-use block. When {@link ToolCallArguments#read}
   * rejects the text, the tool-use block of the assembled message gets the text as a JSON string
   * input.
   */
  static AnthropicMessageStreamAssembler accumulating() {
    return stream -> {
      final MessageAccumulator accumulator = MessageAccumulator.create();
      final Map<Long, String> toolUseIds = new HashMap<>();
      final Map<Long, StringBuilder> inputTexts = new HashMap<>();
      stream.stream()
          .forEach(event -> {
            accumulator.accumulate(event);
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
                        .ifPresent(inputJson ->
                            inputTexts
                                .computeIfAbsent(delta.index(), index -> new StringBuilder())
                                .append(inputJson.partialJson())));
          });

      final Map<String, String> invalidTexts = new HashMap<>();
      inputTexts.forEach((index, text) -> {
        if (toolUseIds.containsKey(index) && isInvalidArgumentsText(text.toString())) {
          invalidTexts.put(toolUseIds.get(index), text.toString());
        }
      });
      return withTextInputs(accumulator.message(), invalidTexts);
    };
  }

  private static Message withTextInputs(Message message, Map<String, String> textsByToolUseId) {
    if (textsByToolUseId.isEmpty()) {
      return message;
    }
    return message.toBuilder()
        .content(
            message.content().stream()
                .map(block ->
                    block
                        .toolUse()
                        .filter(toolUse -> textsByToolUseId.containsKey(toolUse.id()))
                        .map(toolUse ->
                            ContentBlock.ofToolUse(
                                toolUse.toBuilder()
                                    .input(JsonValue.from(textsByToolUseId.get(toolUse.id())))
                                    .build()))
                        .orElse(block))
                .toList())
        .build();
  }

  private static boolean isInvalidArgumentsText(String text) {
    try {
      ToolCallArguments.read(ObjectMappers.jsonMapper(), text);
      return false;
    } catch (JsonProcessingException e) {
      return true;
    }
  }
}
