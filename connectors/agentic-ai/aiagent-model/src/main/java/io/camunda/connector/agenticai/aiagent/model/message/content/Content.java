/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.message.content;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.Map;

/**
 * A content block of a message. It is serialized with the discriminator {@code type}: {@code text},
 * {@code document}, {@code agent_document}, {@code object}, {@code reasoning} or {@code provider}.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
  @JsonSubTypes.Type(value = TextContent.class, name = "text"),
  @JsonSubTypes.Type(value = DocumentContent.class, name = "document"),
  @JsonSubTypes.Type(value = AgentDocumentContent.class, name = "agent_document"),
  @JsonSubTypes.Type(value = ObjectContent.class, name = "object"),
  @JsonSubTypes.Type(value = ReasoningContent.class, name = "reasoning"),
  @JsonSubTypes.Type(value = ProviderContent.class, name = "provider")
})
public sealed interface Content
    permits TextContent,
        DocumentContent,
        AgentDocumentContent,
        ObjectContent,
        ReasoningContent,
        ProviderContent {

  /**
   * The metadata of the content block.
   *
   * @return the metadata
   */
  Map<String, Object> metadata();
}
