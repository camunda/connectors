/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.document;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.util.TokenBuffer;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocument;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentHandle;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentId;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentMarker;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocumentOrigin;
import io.camunda.connector.agenticai.aiagent.model.document.AgentDocuments;
import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.agenticai.aiagent.model.document.ReservedTypeLiteral;
import io.camunda.connector.agenticai.aiagent.model.document.UnsupportedDocumentReferenceException;
import io.camunda.connector.api.document.Document;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Writes and renders the stored form of the objects of an agent instance that tracks its documents,
 * and finds the documents of an object. {@link #mark} writes the stored form of an incoming object,
 * with every document an {@link AgentDocumentMarker} and every object with a reserved type a {@link
 * ReservedTypeLiteral}. {@link #render} turns the stored form into what the model and the agent
 * instance history read, with every marker the {@link AgentDocumentHandle} of its document. {@link
 * #text} and {@link #tree} render one handle. {@link #documents} finds the documents the same way
 * {@link #mark} does, for an agent instance that does not track its documents. The shape of a
 * marker belongs to {@link AgentDocumentMarker}, which the agent also reads and writes without the
 * codec.
 */
public class DocumentMarkerCodec {

  private static final String COLLECTED_DOCUMENTS = "collectedDocuments";

  /**
   * Reads a serialized object back as plain JSON values. It has no modules: the data of the object
   * is never interpreted, such as a map that looks like a document reference or an intrinsic
   * function.
   */
  private static final ObjectMapper PLAIN_READER = JsonMapper.builder().build();

  private final ObjectMapper markingMapper;

  /**
   * @param objectMapper the mapper that writes the object, the one that serializes the messages
   */
  public DocumentMarkerCodec(ObjectMapper objectMapper) {
    this.markingMapper =
        objectMapper
            .copy()
            .registerModule(new SimpleModule().addSerializer(new DocumentSlotWriter()));
  }

  /**
   * An object in its stored form and the agent documents of its documents.
   *
   * @param tree the object as plain JSON values (maps, lists, strings, numbers), or the object
   *     itself when it holds neither a document nor an object with a reserved type
   * @param documents the agent documents of the documents of the object, ingested ({@link
   *     AgentDocument#ingest}) in order of appearance, a document that occurs more than once at its
   *     first occurrence
   */
  public record Marked(Object tree, List<AgentDocument> documents) {

    public Marked {
      documents = List.copyOf(documents);
    }
  }

  /**
   * An object as the model and the history read it, and the markers it had.
   *
   * @param tree the object with every marker replaced by the handle object of its document and
   *     every literal by the object it wraps, or the stored object itself when it holds neither
   * @param markers the markers the object had, one entry per occurrence, in order of appearance
   */
  public record Rendered(Object tree, List<AgentDocumentMarker> markers) {

    public Rendered {
      markers = List.copyOf(markers);
    }
  }

  /**
   * The stored form of an incoming object: every document at any depth, also inside a typed record,
   * becomes the marker of its agent document with the given delivery, and every map whose {@code
   * type} is reserved is wrapped in a literal, its fields marked like any other data. The documents
   * are ingested with {@code origin} before a marker is written.
   *
   * @param value the object as it arrived, such as the content of a tool call result or an event
   * @param origin where the documents enter the conversation
   * @param delivery the delivery every marker of the object gets
   * @throws UnsupportedDocumentReferenceException if a document of the object is not a Camunda
   *     document; the message names the kind of the document and the place of {@code origin}
   */
  public Marked mark(Object value, AgentDocumentOrigin origin, DocumentDelivery delivery) {
    final var documents = new ArrayList<Document>();
    final Object tree = plainTree(value, documents);
    final var ingested = AgentDocument.ingest(documents, origin);
    final var marking = new Marking(documents, delivery);
    final var marked = Objects.requireNonNull(marking.mark(tree));
    return marking.changed ? new Marked(marked, ingested) : new Marked(value, ingested);
  }

  /**
   * The documents of an object at any depth, also inside a typed record, in order of appearance:
   * the documents that {@link #mark} collects before it ingests them, of every kind (Camunda,
   * external, inline). A document that occurs more than once is returned once per occurrence. It
   * ingests nothing and rejects no document, so it serves an agent instance that does not track its
   * documents.
   *
   * @param value the object as it arrived, such as the content of a tool call result or an event
   */
  public List<Document> documents(Object value) {
    final var documents = new ArrayList<Document>();
    try (var buffer = new TokenBuffer(markingMapper, false)) {
      writeSlotted(buffer, value, documents);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Failed to read the documents of the object", e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return List.copyOf(documents);
  }

  /**
   * The object as the model and the history read it: every marker at any depth becomes the handle
   * object of its document, read from {@code documents} (the id only for a document they do not
   * know), and every literal the object it wraps, whose fields are rendered like any other data. A
   * marker-shaped object that a literal wraps stays as it is.
   *
   * @param storedTree an object in its stored form
   * @param documents the agent documents the handles are read from
   */
  public Rendered render(Object storedTree, AgentDocuments documents) {
    final var rendering = new Rendering(documents);
    final var rendered = Objects.requireNonNull(rendering.render(storedTree));
    return new Rendered(rendering.changed ? rendered : storedTree, rendering.markers);
  }

  /** The handle as compact JSON text, the form the model reads for a document at the top level. */
  public String text(AgentDocumentHandle handle) {
    try {
      return markingMapper.writeValueAsString(handle);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to write the document handle", e);
    }
  }

  /**
   * The handle as a JSON object with the keys of {@link #text(AgentDocumentHandle)} in the same
   * order, for a handle that stands on its own in the agent instance history.
   */
  public JsonNode tree(AgentDocumentHandle handle) {
    return markingMapper.valueToTree(handle);
  }

  /** The handle as plain JSON values, for a handle that sits inside an object. */
  private Object handleObject(AgentDocumentHandle handle) {
    return plainTree(handle, new ArrayList<>());
  }

  /**
   * The value as plain JSON values, with a {@link DocumentSlot} at the place of every document and
   * the documents added to {@code documents} in order of appearance.
   */
  private Object plainTree(Object value, List<Document> documents) {
    try (var buffer = new TokenBuffer(markingMapper, false)) {
      writeSlotted(buffer, value, documents);
      return PLAIN_READER.readValue(buffer.asParser(), Object.class);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Failed to read the documents of the object", e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Writes the value to {@code buffer} with a {@link DocumentSlot} at the place of every document,
   * and adds the documents to {@code documents} in order of appearance.
   */
  private void writeSlotted(TokenBuffer buffer, Object value, List<Document> documents)
      throws IOException {
    markingMapper.writer().withAttribute(COLLECTED_DOCUMENTS, documents).writeValue(buffer, value);
  }

  /** The place of a document in a plain tree, by its index in the documents of the tree. */
  private record DocumentSlot(int index) {}

  /** Writes a document as its {@link DocumentSlot} and collects it. */
  private static final class DocumentSlotWriter extends JsonSerializer<Document> {

    @Override
    public Class<Document> handledType() {
      return Document.class;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void serialize(Document document, JsonGenerator gen, SerializerProvider provider)
        throws IOException {
      final var collected = (List<Document>) provider.getAttribute(COLLECTED_DOCUMENTS);
      collected.add(document);
      gen.writeEmbeddedObject(new DocumentSlot(collected.size() - 1));
    }
  }

  /** One walk of {@link #mark}: wraps reserved maps first, then writes the markers. */
  private static final class Marking {

    private final List<Document> documents;
    private final DocumentDelivery delivery;
    private boolean changed;

    private Marking(List<Document> documents, DocumentDelivery delivery) {
      this.documents = documents;
      this.delivery = delivery;
    }

    private @Nullable Object mark(@Nullable Object node) {
      return switch (node) {
        case DocumentSlot slot -> {
          changed = true;
          yield new AgentDocumentMarker(AgentDocumentId.of(documents.get(slot.index())), delivery)
              .toMap();
        }
        case Map<?, ?> map -> {
          final var fields = markFields(map);
          if (ReservedTypeLiteral.isReserved(map)) {
            changed = true;
            yield new ReservedTypeLiteral(fields).toMap();
          }
          yield fields;
        }
        case List<?> list -> list.stream().map(this::mark).toList();
        case null, default -> node;
      };
    }

    private Map<Object, @Nullable Object> markFields(Map<?, ?> map) {
      final var fields = new LinkedHashMap<Object, @Nullable Object>();
      map.forEach((key, value) -> fields.put(key, mark(value)));
      return fields;
    }
  }

  /** One walk of {@link #render}. */
  private final class Rendering {

    private final AgentDocuments documents;
    private final List<AgentDocumentMarker> markers = new ArrayList<>();
    private boolean changed;

    private Rendering(AgentDocuments documents) {
      this.documents = documents;
    }

    private @Nullable Object render(@Nullable Object node) {
      return switch (node) {
        case Map<?, ?> map -> renderMap(map);
        case List<?> list -> list.stream().map(this::render).toList();
        case null, default -> node;
      };
    }

    private Object renderMap(Map<?, ?> map) {
      final var marker = AgentDocumentMarker.from(map);
      if (marker.isPresent()) {
        changed = true;
        markers.add(marker.get());
        return handleObject(AgentDocumentHandle.of(documents, marker.get().id()));
      }
      final var literal = ReservedTypeLiteral.from(map);
      if (literal.isPresent()) {
        changed = true;
        return renderFields(literal.get().value());
      }
      return renderFields(map);
    }

    private Map<Object, @Nullable Object> renderFields(Map<?, ?> map) {
      final var fields = new LinkedHashMap<Object, @Nullable Object>();
      map.forEach((key, value) -> fields.put(key, render(value)));
      return fields;
    }
  }
}
