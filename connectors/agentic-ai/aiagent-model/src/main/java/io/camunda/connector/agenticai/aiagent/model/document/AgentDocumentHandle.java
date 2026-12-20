/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import static io.camunda.connector.agenticai.common.json.ObjectMapperConstants.STRING_OBJECT_MAP_TYPE_REFERENCE;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_DESCRIPTION;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_ENUM;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_PROPERTIES;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_REQUIRED;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.PROPERTY_TYPE;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.TYPE_OBJECT;
import static io.camunda.connector.agenticai.common.jsonschema.JsonSchemaConstants.TYPE_STRING;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

/**
 * What the model reads for a document: a small JSON object that names the document by its id and
 * tells what is known about it without reading it, e.g.
 *
 * <pre>{@code
 * {"type":"camunda.agenticai.documentHandle","id":"doc_0123456789ab","fileName":"a.pdf","contentType":"application/pdf","size":123}
 * }</pre>
 *
 * <p>The keys are written in the order {@code type}, {@code id}, {@code fileName}, {@code
 * contentType}, {@code size}; a null or blank value is omitted. The model passes a document to a
 * tool with the {@code type} and the {@code id}; the other fields are information for the model
 * only. The handle holds no origin: the message it sits in shows where the document came from.
 *
 * <p>The handle is a plain record; the code that shows it to the model writes it as compact JSON
 * text, stable across requests (prompt caching), or as a JSON object with the same keys in the same
 * order, for a handle that sits inside an object.
 *
 * @param type always {@link #TYPE}
 * @param id the id of the document
 * @param fileName the file name, if known
 * @param contentType the content type, if known without reading the content
 * @param size the size in bytes, if known without reading the content
 */
@JsonPropertyOrder({"type", "id", "fileName", "contentType", "size"})
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record AgentDocumentHandle(
    String type,
    String id,
    @Nullable String fileName,
    @Nullable String contentType,
    @Nullable Long size) {

  /** The value of the {@code type} of every handle. */
  public static final String TYPE = "camunda.agenticai.documentHandle";

  /** The JSON field of the {@link #type()}. */
  public static final String FIELD_TYPE = "type";

  /** The JSON field of the {@link #id()}. */
  public static final String FIELD_ID = "id";

  /**
   * How many levels {@link #idsIn} reads, so that a value the model sent cannot exhaust the stack.
   */
  private static final int MAX_WALK_DEPTH = 64;

  /** A handle as the model passes it to a tool: the {@code type} and the {@code id}. */
  public static final String EXAMPLE = "{\"type\":\"" + TYPE + "\",\"id\":\"doc_…\"}";

  // a mapper without the modules of the runtime: it reads every value as plain data, so a value the
  // model sent never turns into a document or runs an intrinsic function; DocumentParameterResolver
  // reads a stored reference with a plain mapper of its own for the same reason
  private static final ObjectMapper DATA_MAPPER = new ObjectMapper();

  private static final ObjectReader JSON_READER =
      DATA_MAPPER.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  public AgentDocumentHandle {
    if (!TYPE.equals(type)) {
      throw new IllegalArgumentException("A document handle has the type '" + TYPE + "'");
    }
    Objects.requireNonNull(id, "id must not be null");
    fileName = StringUtils.defaultIfBlank(fileName, null);
    contentType = StringUtils.defaultIfBlank(contentType, null);
  }

  /**
   * The schema of a document parameter: the object schema of a handle, which requires the {@code
   * type} and the {@code id}.
   *
   * <pre>{@code
   * {
   *   "type": "object",
   *   "description": "<description>",
   *   "properties": {
   *     "type": {"type": "string", "enum": ["camunda.agenticai.documentHandle"]},
   *     "id": {"type": "string", "description": "The id of the document."}
   *   },
   *   "required": ["type", "id"]
   * }
   * }</pre>
   *
   * @param description what the parameter is for, shown to the model; without a description, the
   *     schema has no {@code description}
   * @return an insertion-ordered map
   */
  public static Map<String, Object> schema(@Nullable String description) {
    final var type = new LinkedHashMap<String, Object>();
    type.put(PROPERTY_TYPE, TYPE_STRING);
    type.put(PROPERTY_ENUM, List.of(TYPE));

    final var id = new LinkedHashMap<String, Object>();
    id.put(PROPERTY_TYPE, TYPE_STRING);
    id.put(PROPERTY_DESCRIPTION, "The id of the document.");

    final var properties = new LinkedHashMap<String, Object>();
    properties.put(FIELD_TYPE, type);
    properties.put(FIELD_ID, id);

    final var schema = new LinkedHashMap<String, Object>();
    schema.put(PROPERTY_TYPE, TYPE_OBJECT);
    if (StringUtils.isNotBlank(description)) {
      schema.put(PROPERTY_DESCRIPTION, description);
    }
    schema.put(PROPERTY_PROPERTIES, properties);
    schema.put(PROPERTY_REQUIRED, List.of(FIELD_TYPE, FIELD_ID));
    return schema;
  }

  /**
   * Whether the schema node is the {@link #schema schema of a document parameter}: an object whose
   * {@code properties.type.enum} is exactly {@code ["camunda.agenticai.documentHandle"]}.
   */
  public static boolean isSchema(Map<?, ?> schema) {
    return TYPE_OBJECT.equals(schema.get(PROPERTY_TYPE))
        && schema.get(PROPERTY_PROPERTIES) instanceof Map<?, ?> properties
        && properties.get(FIELD_TYPE) instanceof Map<?, ?> type
        && List.of(TYPE).equals(type.get(PROPERTY_ENUM));
  }

  /**
   * The id of the handle that a value the model passed to a tool stands for: the handle object
   * itself, or the object that a string holds as JSON, when its {@code type} is {@link #TYPE}. The
   * other fields of the object are ignored.
   *
   * @return the id; empty for every other value and for a handle without an id
   */
  public static Optional<AgentDocumentId> idOf(@Nullable Object value) {
    final var object = value instanceof String text ? parseObject(text) : value;
    return object instanceof Map<?, ?> handle
            && TYPE.equals(handle.get(FIELD_TYPE))
            && handle.get(FIELD_ID) instanceof String id
            && !id.isBlank()
        ? Optional.of(AgentDocumentId.of(id))
        : Optional.empty();
  }

  /**
   * The ids of the handles in a value the model passed to a tool, each once, in the order of their
   * first handle. The walk goes through maps, lists and the JSON object that a string holds, and
   * stops at a handle ({@link #idOf}): the other fields of a handle are not read. It never throws:
   * a value that is no handle, and a value nested deeper than the walk reads, holds none.
   *
   * @return the ids; empty for a value without a handle
   */
  public static List<AgentDocumentId> idsIn(@Nullable Object value) {
    final var ids = new LinkedHashSet<AgentDocumentId>();
    collectIds(value, ids, 0);
    return List.copyOf(ids);
  }

  private static void collectIds(@Nullable Object value, Set<AgentDocumentId> ids, int depth) {
    if (depth > MAX_WALK_DEPTH) {
      return;
    }
    final var object = value instanceof String text ? parseObject(text) : value;
    if (object instanceof Map<?, ?> map) {
      final var id = idOf(map);
      if (id.isPresent()) {
        ids.add(id.get());
      } else {
        map.values().forEach(child -> collectIds(child, ids, depth + 1));
      }
    } else if (object instanceof List<?> list) {
      list.forEach(child -> collectIds(child, ids, depth + 1));
    }
  }

  /** The JSON object that a string holds as a whole, or {@code null} for any other string. */
  private static @Nullable Map<?, ?> parseObject(String text) {
    if (!text.stripLeading().startsWith("{")) {
      return null;
    }
    try {
      final JsonNode node = JSON_READER.readTree(text);
      return node != null && node.isObject()
          ? DATA_MAPPER.convertValue(node, STRING_OBJECT_MAP_TYPE_REFERENCE)
          : null;
    } catch (JsonProcessingException | IllegalArgumentException e) {
      return null;
    }
  }

  /**
   * The handle of the document with the given id, read from the known documents; the id only for a
   * document the agent does not know.
   */
  public static AgentDocumentHandle of(AgentDocuments documents, AgentDocumentId id) {
    return documents.find(id).map(AgentDocumentHandle::of).orElseGet(() -> of(id));
  }

  /** The handle of a document the agent does not know: the id only. */
  public static AgentDocumentHandle of(AgentDocumentId id) {
    return new AgentDocumentHandle(TYPE, id.value(), null, null, null);
  }

  /** The handle of a document known to the agent. */
  public static AgentDocumentHandle of(AgentDocument document) {
    return of(document.id(), AgentDocument.Descriptors.of(document.reference()));
  }

  /**
   * The handle of a document, read from its reference without reading its content.
   *
   * @throws UnsupportedDocumentReferenceException if the document is not a Camunda document
   */
  public static AgentDocumentHandle of(Document document) {
    final var id = AgentDocumentId.of(document);
    return of(id, AgentDocument.Descriptors.of((CamundaDocumentReference) document.reference()));
  }

  private static AgentDocumentHandle of(AgentDocumentId id, AgentDocument.Descriptors descriptors) {
    return new AgentDocumentHandle(
        TYPE, id.value(), descriptors.fileName(), descriptors.contentType(), descriptors.size());
  }
}
