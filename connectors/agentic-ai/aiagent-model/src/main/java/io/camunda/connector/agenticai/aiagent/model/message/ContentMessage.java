/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message;

import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import java.util.List;

/** A message that holds content blocks. */
public interface ContentMessage {

  /**
   * The content blocks of the message.
   *
   * @return the content blocks
   */
  List<Content> content();
}
