/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message;

import com.fasterxml.uuid.Generators;
import com.fasterxml.uuid.NoArgGenerator;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** Helpers to create and read messages. */
public class MessageUtil {
  private MessageUtil() {}

  private static final NoArgGenerator ID_GENERATOR = Generators.timeBasedEpochGenerator();

  /**
   * Builder default for {@link Message#id()}; also backfills ids on pre-existing persisted data.
   *
   * @return a new time-based (UUIDv7) id
   */
  public static MessageId generateId() {
    return MessageId.of(ID_GENERATOR.generate());
  }

  /**
   * The content of a message with one text block.
   *
   * @param text the text
   * @return an immutable list with one {@link TextContent}
   */
  public static List<Content> singleTextContent(String text) {
    return List.of(TextContent.textContent(text));
  }

  /**
   * The given content blocks as a list.
   *
   * @param contents the content blocks
   * @return an immutable list of the content blocks
   */
  public static List<Content> content(Content... contents) {
    return List.of(contents);
  }

  /**
   * The system message at the start of the messages.
   *
   * @param messages the messages of the conversation
   * @return the first message if it is a {@link SystemMessage}, otherwise empty
   */
  public static Optional<SystemMessage> leadingSystemMessage(List<Message> messages) {
    return !messages.isEmpty() && messages.getFirst() instanceof SystemMessage systemMessage
        ? Optional.of(systemMessage)
        : Optional.empty();
  }

  /**
   * Flattens a {@link ContentMessage}'s {@link TextContent} blocks to a single string, joined with
   * {@code \n}; non-text content blocks are ignored.
   *
   * @param message the message
   * @return the joined text, empty when the message has no text block
   */
  public static String contentText(ContentMessage message) {
    return message.content().stream()
        .filter(TextContent.class::isInstance)
        .map(c -> ((TextContent) c).text())
        .collect(Collectors.joining("\n"));
  }
}
