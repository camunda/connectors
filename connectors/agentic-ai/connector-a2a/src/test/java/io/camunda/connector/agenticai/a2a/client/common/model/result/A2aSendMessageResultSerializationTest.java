/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.model.result;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDataPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aDocumentPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart;
import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aUrlPart;
import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentFactory;
import io.camunda.connector.api.document.DocumentReference.CamundaDocumentReference;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer;
import io.camunda.connector.document.jackson.JacksonModuleDocumentDeserializer.DocumentModuleSettings;
import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.feel.jackson.JacksonModuleFeelFunction;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import io.camunda.connector.runtime.core.document.DocumentFactoryImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import io.camunda.connector.runtime.core.intrinsic.DefaultIntrinsicFunctionExecutor;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;

class A2aSendMessageResultSerializationTest {

  private final ObjectMapper objectMapper = createObjectMapper();
  private final InMemoryDocumentStore documentStore = InMemoryDocumentStore.INSTANCE;
  private final DocumentFactory documentFactory = new DocumentFactoryImpl(documentStore);

  private static ObjectMapper createObjectMapper() {
    var copy = ConnectorsObjectMapperSupplier.getCopy();
    var documentFactory = new DocumentFactoryImpl(InMemoryDocumentStore.INSTANCE);
    var functionExecutor = new DefaultIntrinsicFunctionExecutor(copy);
    var jacksonModuleDocumentDeserializer =
        new JacksonModuleDocumentDeserializer(
            documentFactory, functionExecutor, DocumentModuleSettings.create());
    return copy.registerModules(
        jacksonModuleDocumentDeserializer,
        new JacksonModuleFeelFunction(),
        new JacksonModuleDocumentSerializer());
  }

  @BeforeEach
  void setUp() {
    documentStore.clear();
  }

  @Test
  void serializesAndDeserializesMessageWithAllPartTypes() throws Exception {
    var document = createDocument("message document", "text/plain", "message.txt");
    var message =
        A2aMessage.builder()
            .role(A2aMessage.Role.AGENT)
            .messageId("msg-1")
            .contextId("ctx-1")
            .taskId("task-1")
            .referenceTaskIds(List.of("ref-1", "ref-2"))
            .metadata(Map.of("messageKey", "messageValue"))
            .parts(
                List.of(
                    A2aTextPart.textPart("plain text"),
                    new A2aTextPart("text with metadata", null, Map.of("source", "agent")),
                    A2aDataPart.dataPart(Map.of("field", "value", "count", 42)),
                    new A2aDataPart(List.of("a", "b"), null, Map.of("kind", "list")),
                    A2aDocumentPart.documentPart(document),
                    new A2aDocumentPart(document, Map.of("role", "attachment"))))
            .build();

    var json = objectMapper.writeValueAsString(message);

    JSONAssert.assertEquals(
        """
        {
          "kind": "message",
          "role": "agent",
          "messageId": "msg-1",
          "contextId": "ctx-1",
          "taskId": "task-1",
          "referenceTaskIds": ["ref-1", "ref-2"],
          "metadata": {"messageKey": "messageValue"},
          "parts": [
            {"type": "text", "text": "plain text"},
            {"type": "text", "text": "text with metadata", "metadata": {"source": "agent"}},
            {"type": "object", "data": {"field": "value", "count": 42}},
            {"type": "object", "data": ["a", "b"], "metadata": {"kind": "list"}},
            {"type": "document", "document": %1$s},
            {"type": "document", "document": %1$s, "metadata": {"role": "attachment"}}
          ]
        }
        """
            .formatted(documentJson(document, "text/plain", "message.txt")),
        json,
        true);

    assertRoundTrip(json, message);
  }

  @Test
  void serializesAndDeserializesMessageWithEmptyMetadata() throws Exception {
    var message =
        A2aMessage.builder()
            .role(A2aMessage.Role.USER)
            .messageId("msg-2")
            .contextId("ctx-2")
            .referenceTaskIds(List.of())
            .metadata(Map.of())
            .parts(
                List.of(
                    new A2aTextPart("empty metadata text", null, Map.of()),
                    new A2aDataPart(Map.of("k", "v"), null, Map.of())))
            .build();

    var json = objectMapper.writeValueAsString(message);

    JSONAssert.assertEquals(
        """
        {
          "kind": "message",
          "role": "user",
          "messageId": "msg-2",
          "contextId": "ctx-2",
          "parts": [
            {"type": "text", "text": "empty metadata text"},
            {"type": "object", "data": {"k": "v"}}
          ]
        }
        """,
        json,
        true);

    var deserialized = objectMapper.readValue(json, A2aSendMessageResult.class);
    assertThat(deserialized).isInstanceOf(A2aMessage.class);
    var deserializedMessage = (A2aMessage) deserialized;
    assertThat(deserializedMessage.parts()).hasSize(2);
    assertThat(deserializedMessage.parts().get(0))
        .isEqualTo(A2aTextPart.textPart("empty metadata text"));
    assertThat(deserializedMessage.parts().get(1))
        .isEqualTo(A2aDataPart.dataPart(Map.of("k", "v")));
  }

  @Test
  void serializesAndDeserializesTaskWithArtifactsAndHistory() throws Exception {
    var artifactDocument = createDocument("artifact document", "application/pdf", "report.pdf");
    var historyDocument = createDocument("history document", "text/plain", "history.txt");
    var timestamp = OffsetDateTime.parse("2026-01-02T03:04:05Z");

    var statusMessage =
        A2aMessage.builder()
            .role(A2aMessage.Role.AGENT)
            .messageId("status-msg")
            .contextId("ctx-1")
            .referenceTaskIds(List.of())
            .metadata(Map.of())
            .parts(List.of(A2aTextPart.textPart("Done")))
            .build();

    var artifact =
        A2aArtifact.builder()
            .artifactId("art-1")
            .name("Report")
            .description("The final report")
            .metadata(Map.of("artifactKey", "artifactValue"))
            .parts(
                List.of(
                    A2aTextPart.textPart("artifact text"),
                    new A2aDataPart(Map.of("result", true), null, Map.of("format", "json")),
                    A2aDocumentPart.documentPart(artifactDocument)))
            .build();

    var emptyArtifact =
        A2aArtifact.builder()
            .artifactId("art-2")
            .metadata(Map.of())
            .parts(List.of(A2aTextPart.textPart("second artifact")))
            .build();

    var historyMessage =
        A2aMessage.builder()
            .role(A2aMessage.Role.USER)
            .messageId("hist-1")
            .contextId("ctx-1")
            .taskId("task-1")
            .referenceTaskIds(List.of())
            .metadata(Map.of("historyKey", "historyValue"))
            .parts(
                List.of(
                    new A2aTextPart("question", null, Map.of("lang", "en")),
                    A2aDocumentPart.documentPart(historyDocument)))
            .build();

    var task =
        A2aTask.builder()
            .id("task-1")
            .contextId("ctx-1")
            .status(
                A2aTaskStatus.builder()
                    .state(A2aTaskStatus.TaskState.COMPLETED)
                    .message(statusMessage)
                    .timestamp(timestamp)
                    .build())
            .metadata(Map.of("taskKey", "taskValue"))
            .artifacts(List.of(artifact, emptyArtifact))
            .history(List.of(historyMessage))
            .build();

    var json = objectMapper.writeValueAsString(task);

    JSONAssert.assertEquals(
        """
        {
          "kind": "task",
          "id": "task-1",
          "contextId": "ctx-1",
          "status": {
            "state": "completed",
            "message": {
              "kind": "message",
              "role": "agent",
              "messageId": "status-msg",
              "contextId": "ctx-1",
              "parts": [{"type": "text", "text": "Done"}]
            },
            "timestamp": "2026-01-02T03:04:05Z"
          },
          "metadata": {"taskKey": "taskValue"},
          "artifacts": [
            {
              "artifactId": "art-1",
              "name": "Report",
              "description": "The final report",
              "parts": [
                {"type": "text", "text": "artifact text"},
                {"type": "object", "data": {"result": true}, "metadata": {"format": "json"}},
                {"type": "document", "document": %1$s}
              ],
              "metadata": {"artifactKey": "artifactValue"}
            },
            {
              "artifactId": "art-2",
              "parts": [{"type": "text", "text": "second artifact"}]
            }
          ],
          "history": [
            {
              "kind": "message",
              "role": "user",
              "messageId": "hist-1",
              "contextId": "ctx-1",
              "taskId": "task-1",
              "metadata": {"historyKey": "historyValue"},
              "parts": [
                {"type": "text", "text": "question", "metadata": {"lang": "en"}},
                {"type": "document", "document": %2$s}
              ]
            }
          ]
        }
        """
            .formatted(
                documentJson(artifactDocument, "application/pdf", "report.pdf"),
                documentJson(historyDocument, "text/plain", "history.txt")),
        json,
        true);

    assertRoundTrip(json, task);
  }

  @Test
  void serializesProtocolFieldsOfMessagesAndArtifacts() throws Exception {
    var artifact =
        A2aArtifact.builder()
            .artifactId("art-1")
            .extensions(List.of("https://example.com/ext/artifact"))
            .parts(List.of(A2aTextPart.textPart("artifact text")))
            .build();
    var task =
        A2aTask.builder()
            .id("task-1")
            .contextId("ctx-1")
            .status(A2aTaskStatus.builder().state(A2aTaskStatus.TaskState.WORKING).build())
            .artifacts(List.of(artifact))
            .history(
                List.of(
                    A2aMessage.builder()
                        .role(A2aMessage.Role.AGENT)
                        .messageId("msg-1")
                        .contextId("ctx-1")
                        .extensions(List.of("https://example.com/ext/message"))
                        .parts(
                            List.of(
                                new A2aTextPart("# Title", "text/markdown", null),
                                new A2aDataPart(Map.of("k", "v"), "application/json", null),
                                new A2aUrlPart(
                                    "https://example.com/a.png",
                                    "image/png",
                                    "a.png",
                                    Map.of("source", "agent"))))
                        .build()))
            .build();

    var json = objectMapper.writeValueAsString(task);

    JSONAssert.assertEquals(
        """
        {
          "kind": "task",
          "id": "task-1",
          "contextId": "ctx-1",
          "status": {"state": "working"},
          "artifacts": [
            {
              "artifactId": "art-1",
              "parts": [{"type": "text", "text": "artifact text"}],
              "extensions": ["https://example.com/ext/artifact"]
            }
          ],
          "history": [
            {
              "kind": "message",
              "role": "agent",
              "messageId": "msg-1",
              "contextId": "ctx-1",
              "extensions": ["https://example.com/ext/message"],
              "parts": [
                {"type": "text", "text": "# Title", "mediaType": "text/markdown"},
                {"type": "object", "data": {"k": "v"}, "mediaType": "application/json"},
                {
                  "type": "url",
                  "url": "https://example.com/a.png",
                  "mediaType": "image/png",
                  "filename": "a.png",
                  "metadata": {"source": "agent"}
                }
              ]
            }
          ]
        }
        """,
        json,
        true);

    assertRoundTrip(json, task);
  }

  @Test
  void deserializesUnknownStateAndRoleAsUnknown() throws Exception {
    var json =
        """
        {
          "kind": "task",
          "id": "task-1",
          "contextId": "ctx-1",
          "status": {
            "state": "some-future-state",
            "message": {"kind": "message", "role": "some-future-role", "messageId": "m", "contextId": "ctx-1", "parts": []}
          }
        }
        """;

    var task = (A2aTask) objectMapper.readValue(json, A2aSendMessageResult.class);

    assertThat(task.status().state()).isEqualTo(A2aTaskStatus.TaskState.UNKNOWN);
    assertThat(requireNonNull(task.status().message()).role()).isEqualTo(A2aMessage.Role.UNKNOWN);
  }

  @Test
  void deserializesResultStoredWithPreviousFieldNames() throws Exception {
    var json =
        """
        {
          "kind": "task",
          "id": "task-1",
          "contextId": "ctx-1",
          "status": {"state": "completed"},
          "artifacts": [
            {"artifactId": "a-1", "contents": [{"type": "object", "content": {"k": "v"}}]}
          ],
          "history": [
            {"kind": "message", "role": "agent", "messageId": "m", "contextId": "ctx-1",
             "contents": [{"type": "text", "text": "hi"}]}
          ]
        }
        """;

    var task = (A2aTask) objectMapper.readValue(json, A2aSendMessageResult.class);

    assertThat(task.artifacts().getFirst().parts())
        .containsExactly(A2aDataPart.dataPart(Map.of("k", "v")));
    assertThat(task.history().getFirst().parts()).containsExactly(A2aTextPart.textPart("hi"));
  }

  @Test
  void serializesResponseEnvelopeWithProtocolVersion() throws Exception {
    var response =
        A2aClientResponse.builder()
            .result(
                A2aMessage.builder()
                    .role(A2aMessage.Role.AGENT)
                    .messageId("msg-1")
                    .contextId("ctx-1")
                    .parts(List.of(A2aTextPart.textPart("hi")))
                    .build())
            .build();

    var json = objectMapper.writeValueAsString(response);

    JSONAssert.assertEquals(
        """
        {
          "result": {
            "kind": "message",
            "role": "agent",
            "messageId": "msg-1",
            "contextId": "ctx-1",
            "parts": [{"type": "text", "text": "hi"}]
          },
          "protocolVersion": "1.0"
        }
        """,
        json,
        true);
    assertThat(objectMapper.readValue(json, A2aClientResponse.class)).isEqualTo(response);
  }

  @Test
  void serializesFullAgentCard() throws Exception {
    var card =
        A2aAgentCard.builder()
            .name("Travel agent")
            .description("Books travel")
            .supportedInterfaces(
                List.of(
                    new A2aAgentCard.AgentInterface(
                        "https://agent.example.com", "JSONRPC", "tenant-1", "1.0")))
            .provider(new A2aAgentCard.AgentProvider("Example Org", "https://example.com"))
            .version("1.2.3")
            .documentationUrl("https://example.com/docs")
            .capabilities(
                new A2aAgentCard.AgentCapabilities(
                    true,
                    false,
                    false,
                    List.of(
                        new A2aAgentCard.AgentExtension(
                            "https://example.com/ext", "An extension", true, Map.of("p", 1)))))
            .securitySchemes(
                Map.of(
                    "bearer", new A2aSecurityScheme.HttpAuth("bearer", "JWT", null),
                    "key", new A2aSecurityScheme.ApiKey("header", "X-API-Key", null),
                    "oauth",
                        new A2aSecurityScheme.OAuth2(
                            new A2aSecurityScheme.OAuthFlows(
                                null,
                                new A2aSecurityScheme.ClientCredentialsFlow(
                                    "https://idp.example.com/token", null, Map.of("read", "Read")),
                                null),
                            null,
                            null),
                    "oidc",
                        new A2aSecurityScheme.OpenIdConnect(
                            "https://idp.example.com/.well-known/openid-configuration", null),
                    "mtls", new A2aSecurityScheme.MutualTls("Client certificate")))
            .securityRequirements(
                List.of(
                    new A2aAgentCard.SecurityRequirement(
                        Map.of("oauth", new A2aAgentCard.StringList(List.of("read"))))))
            .defaultInputModes(List.of("text/plain"))
            .defaultOutputModes(List.of("application/json"))
            .skills(
                List.of(
                    A2aAgentCard.AgentSkill.builder()
                        .id("book")
                        .name("Book")
                        .description("Books a trip")
                        .tags(List.of("travel"))
                        .examples(List.of())
                        .inputModes(List.of("text/plain"))
                        .outputModes(List.of("application/json"))
                        .build()))
            .signatures(
                List.of(new A2aAgentCard.AgentCardSignature("eyJhbGciOiJFUzI1NiJ9", "sig", null)))
            .iconUrl("https://example.com/icon.png")
            .build();

    var json = objectMapper.writeValueAsString(card);

    JSONAssert.assertEquals(
        """
        {
          "kind": "agentCard",
          "name": "Travel agent",
          "description": "Books travel",
          "supportedInterfaces": [
            {"url": "https://agent.example.com", "protocolBinding": "JSONRPC", "tenant": "tenant-1", "protocolVersion": "1.0"}
          ],
          "provider": {"organization": "Example Org", "url": "https://example.com"},
          "version": "1.2.3",
          "documentationUrl": "https://example.com/docs",
          "capabilities": {
            "streaming": true,
            "pushNotifications": false,
            "extendedAgentCard": false,
            "extensions": [
              {"uri": "https://example.com/ext", "description": "An extension", "required": true, "params": {"p": 1}}
            ]
          },
          "securitySchemes": {
            "bearer": {"type": "http", "scheme": "bearer", "bearerFormat": "JWT"},
            "key": {"type": "apiKey", "location": "header", "name": "X-API-Key"},
            "oauth": {
              "type": "oauth2",
              "flows": {
                "clientCredentials": {"tokenUrl": "https://idp.example.com/token", "scopes": {"read": "Read"}}
              }
            },
            "oidc": {"type": "openIdConnect", "openIdConnectUrl": "https://idp.example.com/.well-known/openid-configuration"},
            "mtls": {"type": "mutualTLS", "description": "Client certificate"}
          },
          "securityRequirements": [{"schemes": {"oauth": {"list": ["read"]}}}],
          "defaultInputModes": ["text/plain"],
          "defaultOutputModes": ["application/json"],
          "skills": [
            {
              "id": "book",
              "name": "Book",
              "description": "Books a trip",
              "tags": ["travel"],
              "examples": [],
              "inputModes": ["text/plain"],
              "outputModes": ["application/json"]
            }
          ],
          "signatures": [{"protected": "eyJhbGciOiJFUzI1NiJ9", "signature": "sig"}],
          "iconUrl": "https://example.com/icon.png"
        }
        """,
        json,
        true);
    assertThat(objectMapper.readValue(json, A2aResult.class)).isEqualTo(card);
  }

  private void assertRoundTrip(String json, A2aSendMessageResult original)
      throws JsonProcessingException, JSONException {
    var deserialized = objectMapper.readValue(json, A2aSendMessageResult.class);

    assertThat(deserialized).usingRecursiveComparison().isEqualTo(original);
    JSONAssert.assertEquals(json, objectMapper.writeValueAsString(deserialized), true);
  }

  private Document createDocument(String content, String contentType, String fileName) {
    return documentFactory.create(
        DocumentCreationRequest.from(content.getBytes(StandardCharsets.UTF_8))
            .contentType(contentType)
            .fileName(fileName)
            .build());
  }

  private static String documentJson(Document document, String contentType, String fileName) {
    var reference = (CamundaDocumentReference) document.reference();
    return """
    {
      "camunda.document.type": "camunda",
      "storeId": "in-memory",
      "documentId": "%s",
      "contentHash": "%s",
      "metadata": {"contentType": "%s", "fileName": "%s"}
    }
    """
        .formatted(reference.getDocumentId(), reference.getContentHash(), contentType, fileName);
  }
}
