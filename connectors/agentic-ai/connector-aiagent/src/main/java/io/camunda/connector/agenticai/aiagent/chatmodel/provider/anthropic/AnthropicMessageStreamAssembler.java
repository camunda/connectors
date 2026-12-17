/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.anthropic;

import com.anthropic.core.http.StreamResponse;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.RawMessageStreamEvent;

@FunctionalInterface
public interface AnthropicMessageStreamAssembler {

  Message assemble(StreamResponse<RawMessageStreamEvent> stream);

  /**
   * Default implementation, backed by the vendor SDK's {@link MessageAccumulator}. The input of a
   * streamed tool use that has text, other than blank text, is in the message as that text, as a
   * string. {@link AnthropicMessageResponseConverter} reads it as the JSON arguments of the call.
   */
  static AnthropicMessageStreamAssembler accumulating() {
    return stream -> {
      final MessageAccumulator accumulator = MessageAccumulator.create();
      final AnthropicToolInputText toolInputText = new AnthropicToolInputText();
      stream.stream()
          .forEach(event -> {
            toolInputText.observe(event);
            accumulator.accumulate(event);
          });
      return toolInputText.apply(accumulator.message());
    };
  }
}
