/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.chatmodel.provider.langchain4j.tool;

import static dev.langchain4j.data.message.ToolExecutionResultMessage.toolExecutionResultMessage;
import static io.camunda.connector.agenticai.common.json.JacksonExceptionMessageExtractor.humanReadableJsonProcessingExceptionMessage;
import static io.camunda.connector.agenticai.common.json.ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import io.camunda.connector.agenticai.aiagent.chatmodel.provider.UnexpandedAgentDocumentException;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.DocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ProviderContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.ReasoningContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.TextContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall.InvalidJsonArguments;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResult;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCallResultContent;
import io.camunda.connector.api.error.ConnectorException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

public class ToolCallConverterImpl implements ToolCallConverter {

  private final ObjectMapper objectMapper;

  public ToolCallConverterImpl(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  @Override
  public ToolExecutionRequest asToolExecutionRequest(ToolCall toolCall) {
    try {
      return ToolExecutionRequest.builder()
          .id(toolCall.id())
          .name(toolCall.name())
          .arguments(objectMapper.writeValueAsString(toolCall.arguments()))
          .build();
    } catch (JsonProcessingException e) {
      throw new ConnectorException(
          "Failed to serialize tool call results for tool '%s': %s"
              .formatted(toolCall.name(), humanReadableJsonProcessingExceptionMessage(e)));
    }
  }

  @Override
  public ToolCall asToolCall(ToolExecutionRequest toolExecutionRequest) {
    return asToolCall(
        Optional.ofNullable(toolExecutionRequest.id())
            .filter(StringUtils::isNotBlank)
            .orElse(UUID.randomUUID().toString()),
        toolExecutionRequest.name(),
        toolExecutionRequest.arguments());
  }

  private ToolCall asToolCall(String id, String name, @Nullable String inputJson) {
    if (StringUtils.isBlank(inputJson)) {
      return new ToolCall(id, name, Map.of());
    }
    try {
      Map<String, Object> arguments =
          objectMapper
              .readerFor(STRING_OBJECT_MAP_TYPE_REFERENCE)
              .without(DeserializationFeature.UNWRAP_SINGLE_VALUE_ARRAYS)
              .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
              .readValue(inputJson);
      return new ToolCall(id, name, arguments == null ? Map.of() : arguments);
    } catch (JsonProcessingException e) {
      return new ToolCall(id, name, Map.of()).markedInvalid(InvalidJsonArguments.of(inputJson, e));
    } catch (Exception e) {
      throw new ConnectorException(
          "Failed to deserialize tool call results for tool '%s': %s"
              .formatted(name, e.getMessage()));
    }
  }

  /**
   * Converts the result of a tool call to a {@link ToolExecutionResultMessage}.
   *
   * <p>If the result is not a string, it will be serialized to a JSON string using the connectors
   * ObjectMapper. Document instances in the content tree are serialized as document references.
   */
  @Override
  public ToolExecutionResultMessage asToolExecutionResultMessage(
      ToolCallResultContent toolCallResult) {
    final var id = Objects.requireNonNullElse(toolCallResult.id(), "");
    final var name = Objects.requireNonNullElse(toolCallResult.name(), "");

    var content = contentAsString(name, toolCallResult.content());
    if (StringUtils.isBlank(content)) {
      content = ToolCallResult.CONTENT_NO_RESULT;
    }

    return toolExecutionResultMessage(id, name, content);
  }

  private @Nullable String contentAsString(String toolName, List<Content> content) {
    if (content.isEmpty()) {
      return null;
    }
    return content.stream()
        .map(e -> contentElementAsString(toolName, e))
        .collect(Collectors.joining("\n"));
  }

  private String contentElementAsString(String toolName, Content content) {
    try {
      return switch (content) {
        case TextContent t -> t.text();
        case AgentDocumentContent block -> throw new UnexpandedAgentDocumentException(block);
        case ObjectContent o -> objectMapper.writeValueAsString(o.content());
        case DocumentContent d -> objectMapper.writeValueAsString(d.document());
        case ReasoningContent ignored ->
            throw new IllegalArgumentException(
                "Reasoning content is not expected in tool call results");
        case ProviderContent ignored ->
            throw new IllegalArgumentException(
                "Provider content is not expected in tool call results");
      };
    } catch (JsonProcessingException e) {
      throw new ConnectorException(
          "Failed to convert result of tool call '%s' to string: %s"
              .formatted(toolName, humanReadableJsonProcessingExceptionMessage(e)));
    }
  }
}
