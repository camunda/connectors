/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.tool.runtime;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.util.TokenBuffer;
import io.camunda.connector.agenticai.aiagent.agent.AgentErrorCodes;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeTool;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolContext;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolException;
import io.camunda.connector.agenticai.aiagent.api.tool.RuntimeToolResult;
import io.camunda.connector.agenticai.aiagent.document.DocumentParameterResolver;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.AgentExecutionContext;
import io.camunda.connector.agenticai.aiagent.model.AgentFeatures;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentHandling;
import io.camunda.connector.agenticai.aiagent.model.message.content.AgentDocumentContent;
import io.camunda.connector.agenticai.aiagent.model.message.content.Content;
import io.camunda.connector.agenticai.aiagent.model.message.content.ObjectContent;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.error.ConnectorException;
import java.io.IOException;
import java.io.Serial;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The runtime tools registered as beans: offers the enabled ones to the model and executes their
 * calls, the one place a {@link RuntimeTool} is called. An agent instance created without the
 * runtime tools feature (see {@code AgentFeatures#RUNTIME_TOOLS}) has none. An enabled tool with a
 * document parameter fails the job when the agent instance cannot be offered it (see {@link
 * DocumentHandling#canOffer}), an instance that does not track its documents.
 */
public class RuntimeTools {

  private static final Logger LOGGER = LoggerFactory.getLogger(RuntimeTools.class);

  private record Registration(RuntimeTool tool, ToolDefinition definition) {}

  private final Map<String, Registration> registrationsByName;

  /**
   * Reads an object of a result back as plain JSON values. It has no modules: the data of the
   * object is never interpreted, and a document stays the document the tool returned.
   */
  private static final ObjectMapper PLAIN_READER = JsonMapper.builder().build();

  private final ObjectMapper argumentsMapper;
  private final ObjectMapper resultMapper;
  private final DocumentParameterResolver documentParameterResolver;

  /**
   * @throws IllegalStateException if two tools have the same name, a name is blank or a definition
   *     is not of kind {@link ToolKind#RUNTIME}
   */
  public RuntimeTools(
      List<RuntimeTool> tools,
      ObjectMapper objectMapper,
      DocumentParameterResolver documentParameterResolver) {
    this.registrationsByName = register(tools);
    this.argumentsMapper = RuntimeToolCallImpl.argumentsMapper(objectMapper);
    this.resultMapper =
        objectMapper
            .copy()
            .registerModule(
                new SimpleModule()
                    .addSerializer(new DocumentAsItIs())
                    .addSerializer(new NoAgentDocument())
                    .addSerializer(new NoAgentDocumentContent()));
    this.documentParameterResolver = documentParameterResolver;
  }

  /**
   * The definitions of the enabled tools in registration order.
   *
   * @throws ConnectorException with code {@code DOCUMENT_PARAMETER_SCHEMA_INVALID} if an enabled
   *     tool has a document parameter and the agent instance cannot be offered it (see {@link
   *     DocumentHandling#canOffer})
   */
  public List<ToolDefinition> enabledDefinitions(
      AgentExecutionContext executionContext, AgentContext agentContext) {
    if (!agentContext.supports(AgentFeatures.RUNTIME_TOOLS)) {
      return List.of();
    }
    final var context = new RuntimeToolContextImpl(executionContext, agentContext);
    final var definitions =
        registrationsByName.values().stream()
            .filter(registration -> registration.tool().isEnabled(context))
            .map(Registration::definition)
            .toList();
    definitions.forEach(definition -> requireOfferable(agentContext, definition));
    return definitions;
  }

  /** A tool takes a document only when the agent instance tracks its documents. */
  private static void requireOfferable(AgentContext agentContext, ToolDefinition definition) {
    if (!agentContext.documentHandling().canOffer(definition)) {
      throw new ConnectorException(
          AgentErrorCodes.ERROR_CODE_DOCUMENT_PARAMETER_SCHEMA_INVALID,
          "Invalid tool '%s': The tool takes a document, which requires an agent instance with document reference support."
              .formatted(definition.name()));
    }
  }

  /**
   * Executes the calls of runtime tools offered in this job one after the other and returns one
   * execution per call in call order.
   *
   * <p>The document parameters of a call are resolved by {@link DocumentParameterResolver#resolve}
   * with the definition the tool is registered with before the tool is called. A call of a tool
   * that is not enabled when it is executed gets an error result, and so does a call with an
   * invalid document parameter, and a {@link RuntimeToolException}. Any other exception propagates.
   * A result that holds an {@link AgentDocument} or an {@link AgentDocumentContent} block fails the
   * job with an {@link IllegalArgumentException}, a defect of the tool.
   *
   * <p>The admission checked the document parameters against the definition offered in the job of
   * the assistant message. When the message also has calls of process tools, the runtime calls are
   * executed in a later job, and the definition of a tool can differ there, such as after an update
   * of the connector runtime. That is when a call has an invalid document parameter here.
   */
  public List<RuntimeToolExecution> execute(
      AgentExecutionContext executionContext, AgentContext agentContext, List<ToolCall> calls) {
    final var context = new RuntimeToolContextImpl(executionContext, agentContext);
    return calls.stream().map(call -> execute(context, call)).toList();
  }

  private RuntimeToolExecution execute(RuntimeToolContext context, ToolCall toolCall) {
    final var startedAt = OffsetDateTime.now(ZoneId.systemDefault());
    final var result =
        findEnabled(context, toolCall.name())
            .map(registration -> callTool(context, registration, toolCall))
            .orElseGet(() ->
                RuntimeToolResult.error(
                    "The tool '%s' is not available.".formatted(toolCall.name())));
    final var completedAt = OffsetDateTime.now(ZoneId.systemDefault());
    return new RuntimeToolExecution(toolCall, result, startedAt, completedAt);
  }

  private Optional<Registration> findEnabled(RuntimeToolContext context, String name) {
    if (!context.agentContext().supports(AgentFeatures.RUNTIME_TOOLS)) {
      return Optional.empty();
    }
    return Optional.ofNullable(registrationsByName.get(name))
        .filter(registration -> registration.tool().isEnabled(context));
  }

  private RuntimeToolResult callTool(
      RuntimeToolContext context, Registration registration, ToolCall toolCall) {
    return switch (documentParameterResolver.resolve(
        context.agentContext(), registration.definition(), toolCall)) {
      case DocumentParameterResolver.Resolution.Invalid invalid ->
          RuntimeToolResult.error(invalid.message());
      case DocumentParameterResolver.Resolution.Resolved resolved ->
          callTool(context, registration.tool(), toolCall, resolved.arguments());
    };
  }

  private RuntimeToolResult callTool(
      RuntimeToolContext context,
      RuntimeTool tool,
      ToolCall toolCall,
      Map<String, Object> arguments) {
    final var runtimeToolCall =
        new RuntimeToolCallImpl(toolCall.id(), toolCall.name(), arguments, argumentsMapper);

    RuntimeToolResult result;
    try {
      result = tool.call(context, runtimeToolCall);
    } catch (RuntimeToolException e) {
      LOGGER.debug("Runtime tool '{}' rejected the call '{}'", toolCall.name(), toolCall.id(), e);
      result = RuntimeToolResult.error(e.getMessage());
    }
    Objects.requireNonNull(
        result, "The runtime tool '%s' returned no result".formatted(toolCall.name()));
    if (!(result instanceof RuntimeToolResult.Success success)) {
      return result;
    }
    success.content().stream()
        .filter(AgentDocumentContent.class::isInstance)
        .map(AgentDocumentContent.class::cast)
        .findFirst()
        .ifPresent(reference -> {
          throw documentOfTheAgentInResult(toolCall, AgentDocumentInResult.of(reference), null);
        });
    return new RuntimeToolResult.Success(
        success.content().stream().map(content -> plainContent(toolCall, content)).toList(),
        success.effects());
  }

  /**
   * An object block with its object as plain JSON values (maps, lists, strings, numbers, booleans)
   * and its documents at any depth, also those in a record or another object. The agent finds the
   * documents of plain JSON values, and the object is the one a later job reads from the
   * conversation.
   *
   * <p>A result holds a document as the {@link Document} of the connector SDK ({@link
   * RuntimeToolContext#document}). The model works with the handles of documents and has no use for
   * the store details of an {@link AgentDocument}, so an {@link AgentDocument} in a result is a
   * defect of the tool and fails the job. An {@link AgentDocumentContent} block, the reference of
   * the conversation, fails the job too, also one nested in the object, because content comes only
   * through an effect.
   */
  private Content plainContent(ToolCall toolCall, Content content) {
    if (!(content instanceof ObjectContent objectContent)) {
      return content;
    }
    try (var buffer = new TokenBuffer(resultMapper, false)) {
      resultMapper.writeValue(buffer, objectContent.content());
      final Object plain = PLAIN_READER.readValue(buffer.asParser(), Object.class);
      return new ObjectContent(plain, objectContent.metadata());
    } catch (IOException e) {
      final var inResult = ExceptionUtils.throwableOfType(e, AgentDocumentInResult.class);
      if (inResult != null) {
        throw documentOfTheAgentInResult(toolCall, inResult, e);
      }
      throw new UncheckedIOException(e);
    }
  }

  private static IllegalArgumentException documentOfTheAgentInResult(
      ToolCall toolCall, AgentDocumentInResult inResult, @Nullable Throwable cause) {
    return new IllegalArgumentException(
        "The runtime tool '%s' returned %s in its result; a result holds the document of the connector SDK (RuntimeToolContext#document)"
            .formatted(toolCall.name(), inResult.getMessage()),
        cause);
  }

  private static Map<String, Registration> register(List<RuntimeTool> tools) {
    final var registrations = new LinkedHashMap<String, Registration>();
    for (final var tool : tools) {
      final var definition = tool.definition();
      final var name = definition.name();
      if (name.isBlank()) {
        throw new IllegalStateException("A runtime tool must have a non-blank name");
      }
      if (definition.kind() != ToolKind.RUNTIME) {
        throw new IllegalStateException(
            "The runtime tool '%s' must declare the kind %s in its definition."
                .formatted(name, ToolKind.RUNTIME));
      }
      if (registrations.putIfAbsent(name, new Registration(tool, definition)) != null) {
        throw new IllegalStateException(
            "More than one runtime tool is named '%s'; runtime tool names must be unique."
                .formatted(name));
      }
    }
    return registrations;
  }

  /** Writes a document as itself, so that the plain JSON values keep the document. */
  private static final class DocumentAsItIs extends JsonSerializer<Document> {

    @Override
    public Class<Document> handledType() {
      return Document.class;
    }

    @Override
    public void serialize(Document document, JsonGenerator gen, SerializerProvider provider)
        throws IOException {
      gen.writeEmbeddedObject(document);
    }
  }

  /** Fails the serialization of an agent document, see {@link #plainContent}. */
  private static final class NoAgentDocument extends JsonSerializer<AgentDocument> {

    @Override
    public Class<AgentDocument> handledType() {
      return AgentDocument.class;
    }

    @Override
    public void serialize(AgentDocument document, JsonGenerator gen, SerializerProvider provider) {
      throw AgentDocumentInResult.of(document);
    }

    @Override
    public void serializeWithType(
        AgentDocument document,
        JsonGenerator gen,
        SerializerProvider provider,
        TypeSerializer typeSerializer) {
      serialize(document, gen, provider);
    }
  }

  /**
   * Fails the serialization of a document block of the conversation nested in an object, see {@link
   * #plainContent}.
   */
  private static final class NoAgentDocumentContent extends JsonSerializer<AgentDocumentContent> {

    @Override
    public Class<AgentDocumentContent> handledType() {
      return AgentDocumentContent.class;
    }

    @Override
    public void serialize(
        AgentDocumentContent reference, JsonGenerator gen, SerializerProvider provider) {
      throw AgentDocumentInResult.of(reference);
    }

    @Override
    public void serializeWithType(
        AgentDocumentContent reference,
        JsonGenerator gen,
        SerializerProvider provider,
        TypeSerializer typeSerializer) {
      serialize(reference, gen, provider);
    }
  }

  /** A document of the agent in a result; the message names it. */
  private static final class AgentDocumentInResult extends RuntimeException {

    @Serial private static final long serialVersionUID = 1L;

    private AgentDocumentInResult(String message) {
      super(message);
    }

    static AgentDocumentInResult of(AgentDocument document) {
      return new AgentDocumentInResult("the agent document '%s'".formatted(document.id().value()));
    }

    static AgentDocumentInResult of(AgentDocumentContent reference) {
      return new AgentDocumentInResult(
          "a reference to the document '%s'".formatted(reference.id().value()));
    }
  }
}
