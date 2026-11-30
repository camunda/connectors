/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.camunda.connector.agenticai.aiagent.model.AgentContext;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentHandling;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter;
import io.camunda.connector.agenticai.aiagent.model.tool.DocumentParameter.Step;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolCall;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolDefinition;
import io.camunda.connector.agenticai.aiagent.model.tool.ToolKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Resolves the {@link DocumentParameter document parameters} of a tool call. The value of a
 * document parameter must be the handle of a document the agent knows:
 *
 * <pre>{@code
 * {"type": "camunda.agenticai.document", "id": "doc_0123456789ab"}
 * }</pre>
 *
 * A string that holds such an object as JSON is a handle too. Other fields of the object are
 * ignored. Every handle is replaced by the Camunda document reference JSON of the document for a
 * tool of the process, and by the {@link AgentDocumentId} of the document for a runtime tool. Any
 * other value is invalid, and the call gets one problem per invalid value, which tells the model
 * what to pass instead.
 */
public class DocumentParameterResolver {

  private static final String HANDLE_EXAMPLE =
      "a JSON object such as {\"type\":\"%s\",\"id\":\"doc_…\"}."
          .formatted(AgentDocumentHandle.TYPE);

  // a mapper without the modules of the runtime: it reads every value as plain data, so neither a
  // value the model sent nor a stored reference turns into a document or runs an intrinsic function
  private static final ObjectMapper DATA_MAPPER = new ObjectMapper();

  private static final ObjectReader JSON_READER =
      DATA_MAPPER.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  private final ObjectMapper referenceMapper;

  public DocumentParameterResolver(ObjectMapper objectMapper) {
    this.referenceMapper = objectMapper;
  }

  /** Outcome of resolving the document parameters of one tool call. */
  public sealed interface Resolution {

    /**
     * All document parameters are valid; {@code arguments} carry the document references or, for a
     * runtime tool, the {@link AgentDocumentId}s.
     */
    record Resolved(Map<String, Object> arguments) implements Resolution {}

    /**
     * At least one document parameter is invalid; one problem per invalid value.
     *
     * @param problems the problem texts
     * @param paths the path of each problem in the arguments, such as {@code message.files[1]}, in
     *     the order of the problems
     */
    record Invalid(List<String> problems, List<String> paths) implements Resolution {
      public Invalid {
        problems = List.copyOf(problems);
        paths = List.copyOf(paths);
      }

      /** The problems as one text, the error the model reads. */
      public String message() {
        return String.join(" ", problems);
      }
    }
  }

  /**
   * Resolves the document parameters of a call of the tool {@code definition}. The arguments stay
   * as they are when the agent instance does not track its documents or the tool has no document
   * parameters.
   *
   * <p>The admission of a call decides with this method whether the call is valid. The execution of
   * a runtime call uses it too: it can run in a later job than the admission, with the definition
   * the tool is registered with then.
   */
  public Resolution resolve(
      AgentContext agentContext, ToolDefinition definition, ToolCall toolCall) {
    final var parameters = definition.documentParameters();
    if (parameters.isEmpty()) {
      return new Resolution.Resolved(toolCall.arguments());
    }
    return switch (agentContext.documentHandling()) {
      case DocumentHandling.Untracked ignored -> new Resolution.Resolved(toolCall.arguments());
      case DocumentHandling.Tracked tracked ->
          new CallResolution(tracked.documents(), replacement(definition.kind()))
              .resolve(parameters, withDecodedHandles(parameters, toolCall.arguments()));
    };
  }

  /**
   * The arguments of a call of the tool {@code definition} in which each string at a document
   * parameter that holds the JSON object of a handle is replaced by that object. Any other value
   * stays as it is, and the arguments of the call do not change.
   */
  public Map<String, Object> withDecodedHandles(
      ToolDefinition definition, Map<String, Object> arguments) {
    return withDecodedHandles(definition.documentParameters(), arguments);
  }

  // the arguments are a JSON object, and a decoded object keeps its keys
  @SuppressWarnings("unchecked")
  private static Map<String, Object> withDecodedHandles(
      List<DocumentParameter> parameters, Map<String, Object> arguments) {
    Map<String, Object> decoded = arguments;
    for (final var parameter : parameters) {
      decoded = (Map<String, Object>) Objects.requireNonNull(decode(decoded, parameter.path()));
    }
    return decoded;
  }

  /** Decodes the value at the end of {@code steps}, which lead from {@code value} to it. */
  private static @Nullable Object decode(@Nullable Object value, List<Step> steps) {
    if (steps.isEmpty()) {
      return decodedHandle(value);
    }
    final var rest = steps.subList(1, steps.size());
    return switch (steps.getFirst()) {
      case Step.Property(var name) -> {
        if (!(value instanceof Map<?, ?> object) || object.get(name) == null) {
          yield value;
        }
        final var copy = new LinkedHashMap<Object, Object>(object);
        copy.put(name, decode(object.get(name), rest));
        yield copy;
      }
      case Step.Items() -> {
        if (!(value instanceof List<?> list)) {
          yield value;
        }
        final var copy = new ArrayList<@Nullable Object>(list.size());
        list.forEach(item -> copy.add(decode(item, rest)));
        yield copy;
      }
    };
  }

  private static @Nullable Object decodedHandle(@Nullable Object value) {
    final var object = value instanceof String text ? parseObject(text) : null;
    return handleId(object) != null ? object : value;
  }

  /**
   * The arguments of an admitted call with its document parameters resolved, see {@link #resolve}.
   * The admission rejects a call with an invalid document parameter, so a call that was admitted
   * against the same agent context and definition resolves.
   *
   * @throws IllegalStateException if a document parameter of the call is invalid
   */
  public Map<String, Object> resolveArguments(
      AgentContext agentContext, ToolDefinition definition, ToolCall toolCall) {
    return switch (resolve(agentContext, definition, toolCall)) {
      case Resolution.Resolved resolved -> resolved.arguments();
      case Resolution.Invalid invalid ->
          throw new IllegalStateException(
              "The call '%s' of the tool '%s' was admitted, but its document parameters are invalid: %s"
                  .formatted(toolCall.id(), toolCall.name(), invalid.message()));
    };
  }

  private Function<AgentDocument, Object> replacement(ToolKind kind) {
    return switch (kind) {
      case PROCESS -> this::referenceJson;
      case RUNTIME -> AgentDocument::id;
    };
  }

  /** The document reference in the JSON format it is persisted in. */
  private Object referenceJson(AgentDocument document) {
    return DATA_MAPPER.convertValue(
        referenceMapper.valueToTree(document).path("reference"),
        new TypeReference<Map<String, Object>>() {});
  }

  /**
   * The resolution of one call: the documents it can name, what replaces a document, and the
   * problems found. Every method takes the value and its path in the arguments, such as {@code
   * message.files[1]}, which the problems name.
   */
  private static final class CallResolution {

    private final AgentDocuments documents;
    private final Function<AgentDocument, Object> replacement;
    private final List<String> problems = new ArrayList<>();
    private final List<String> paths = new ArrayList<>();

    private CallResolution(AgentDocuments documents, Function<AgentDocument, Object> replacement) {
      this.documents = documents;
      this.replacement = replacement;
    }

    // the arguments are a JSON object, and a resolved object is never null and keeps its keys
    @SuppressWarnings("unchecked")
    Resolution resolve(List<DocumentParameter> parameters, Map<String, Object> decodedArguments) {
      Map<String, Object> arguments = decodedArguments;
      for (final var parameter : parameters) {
        arguments =
            (Map<String, Object>) Objects.requireNonNull(resolve(arguments, "", parameter.path()));
      }
      return problems.isEmpty()
          ? new Resolution.Resolved(arguments)
          : new Resolution.Invalid(problems, paths);
    }

    /** Resolves the document at the end of {@code steps}, which lead from {@code value} to it. */
    private @Nullable Object resolve(@Nullable Object value, String path, List<Step> steps) {
      if (steps.isEmpty()) {
        return resolveDocument(value, path);
      }
      final var rest = steps.subList(1, steps.size());
      return switch (steps.getFirst()) {
        case Step.Property(var name) -> resolveProperty(value, path, name, rest);
        case Step.Items() -> resolveItems(value, path, rest);
      };
    }

    /** A missing or {@code null} property stays as it is. */
    private @Nullable Object resolveProperty(
        @Nullable Object value, String path, String name, List<Step> rest) {
      if (!(value instanceof Map<?, ?> object)) {
        report(path, "Parameter '%s' must be an object.".formatted(path));
        return value;
      }
      final var property = object.get(name);
      if (property == null) {
        return value;
      }
      final var copy = new LinkedHashMap<Object, Object>(object);
      copy.put(name, resolve(property, path.isEmpty() ? name : path + "." + name, rest));
      return copy;
    }

    private @Nullable Object resolveItems(@Nullable Object value, String path, List<Step> rest) {
      if (!(value instanceof List<?> list)) {
        report(path, "Parameter '%s' must be an array.".formatted(path));
        return value;
      }
      final var copy = new ArrayList<@Nullable Object>(list.size());
      for (int i = 0; i < list.size(); i++) {
        copy.add(resolve(list.get(i), path + "[" + i + "]", rest));
      }
      return copy;
    }

    private void report(String path, String problem) {
      paths.add(path);
      problems.add(problem);
    }

    private @Nullable Object resolveDocument(@Nullable Object value, String path) {
      if (documents.isEmpty()) {
        report(
            path,
            ("Parameter '%s' takes a document, but the conversation has no documents."
                    + " Do not pass a document.")
                .formatted(path));
        return value;
      }
      final var id = handleId(value);
      if (id == null) {
        report(
            path,
            "Parameter '%s' must be the handle of a document from the conversation: %s"
                .formatted(path, HANDLE_EXAMPLE));
        return value;
      }
      final var document = documents.find(AgentDocumentId.of(id));
      if (document.isEmpty()) {
        report(
            path,
            ("Parameter '%s' has the id '%s', but the conversation has no document with this id."
                    + " Pass the handle of a document from the conversation: %s")
                .formatted(path, id, HANDLE_EXAMPLE));
        return value;
      }
      return replacement.apply(document.get());
    }
  }

  /**
   * The id of the handle a value stands for, when it is an object whose {@code type} is the handle
   * type; {@code null} for every other value and for a handle without an id.
   */
  private static @Nullable String handleId(@Nullable Object value) {
    return value instanceof Map<?, ?> handle
            && AgentDocumentHandle.TYPE.equals(handle.get(AgentDocumentHandle.FIELD_TYPE))
            && handle.get(AgentDocumentHandle.FIELD_ID) instanceof String id
            && !id.isBlank()
        ? id
        : null;
  }

  /** The JSON object a string holds as a whole, or {@code null} for any other string. */
  private static @Nullable Map<?, ?> parseObject(String text) {
    if (!text.stripLeading().startsWith("{")) {
      return null;
    }
    try {
      final JsonNode node = JSON_READER.readTree(text);
      return node != null && node.isObject()
          ? DATA_MAPPER.convertValue(node, new TypeReference<Map<String, Object>>() {})
          : null;
    } catch (JsonProcessingException | IllegalArgumentException e) {
      return null;
    }
  }
}
