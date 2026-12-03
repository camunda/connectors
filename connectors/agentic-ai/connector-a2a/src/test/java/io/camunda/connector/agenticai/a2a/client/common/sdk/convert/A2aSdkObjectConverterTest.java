/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.a2a.client.common.sdk.convert;

import static io.camunda.connector.agenticai.a2a.client.common.model.part.A2aTextPart.textPart;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.connector.agenticai.a2a.client.common.model.part.A2aPart;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aAgentCard;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aMessage;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aSecurityScheme;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTask;
import io.camunda.connector.agenticai.a2a.client.common.model.result.A2aTaskStatus;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentCardSignature;
import org.a2aproject.sdk.spec.AgentExtension;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentProvider;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.Artifact;
import org.a2aproject.sdk.spec.AuthorizationCodeOAuthFlow;
import org.a2aproject.sdk.spec.ClientCredentialsOAuthFlow;
import org.a2aproject.sdk.spec.DeviceCodeOAuthFlow;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MutualTLSSecurityScheme;
import org.a2aproject.sdk.spec.OAuth2SecurityScheme;
import org.a2aproject.sdk.spec.OAuthFlows;
import org.a2aproject.sdk.spec.OpenIdConnectSecurityScheme;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class A2aSdkObjectConverterTest {

  @Mock private A2aPartConverter partConverter;

  private A2aSdkObjectConverterImpl converter;

  @BeforeEach
  void setUp() {
    converter = new A2aSdkObjectConverterImpl(partConverter);
  }

  @Nested
  class ConvertMessage {

    @Test
    void shouldConvertMessageWithBasicFields() {
      List<A2aPart> contents = List.of(textPart("Hello from agent"));
      Message message =
          Message.builder()
              .messageId("msg-123")
              .contextId("ctx-456")
              .role(Message.Role.ROLE_AGENT)
              .parts(List.of(new TextPart("Hello from agent")))
              .build();

      when(partConverter.convert(message.parts())).thenReturn(contents);

      A2aMessage result = converter.convert(message);

      assertThat(result.messageId()).isEqualTo("msg-123");
      assertThat(result.contextId()).isEqualTo("ctx-456");
      assertThat(result.role()).isEqualTo(A2aMessage.Role.AGENT);
      assertThat(result.parts()).isEqualTo(contents);
    }

    @Test
    void shouldIncludeAllMessageFields() {
      List<A2aPart> contents = List.of(textPart("text"));
      Message message =
          Message.builder()
              .messageId("msg-1")
              .contextId("ctx-1")
              .taskId("task-1")
              .referenceTaskIds(List.of("ref-1", "ref-2"))
              .metadata(Map.of("key", "value"))
              .role(Message.Role.ROLE_AGENT)
              .parts(List.of(new TextPart("text")))
              .build();

      when(partConverter.convert(message.parts())).thenReturn(contents);

      A2aMessage result = converter.convert(message);

      assertThat(result.messageId()).isEqualTo("msg-1");
      assertThat(result.contextId()).isEqualTo("ctx-1");
      assertThat(result.taskId()).isEqualTo("task-1");
      assertThat(result.referenceTaskIds()).containsExactly("ref-1", "ref-2");
      assertThat(result.metadata()).containsEntry("key", "value");
      assertThat(result.role()).isEqualTo(A2aMessage.Role.AGENT);
      assertThat(result.parts()).isEqualTo(contents);
    }

    static Stream<Arguments> roleTable() {
      return Stream.of(
          arguments(Message.Role.ROLE_USER, A2aMessage.Role.USER),
          arguments(Message.Role.ROLE_AGENT, A2aMessage.Role.AGENT),
          arguments(Message.Role.ROLE_UNSPECIFIED, A2aMessage.Role.UNKNOWN),
          arguments(null, A2aMessage.Role.UNKNOWN));
    }

    @ParameterizedTest
    @MethodSource("roleTable")
    void shouldMapEveryRole(Message.@Nullable Role role, A2aMessage.Role expected) {
      Message message = mock(Message.class);
      when(message.messageId()).thenReturn("msg-1");
      when(message.contextId()).thenReturn("ctx-1");
      when(message.role()).thenReturn(role);
      when(message.parts()).thenReturn(List.of());

      assertThat(converter.convert(message).role()).isEqualTo(expected);
    }

    @Test
    void shouldPassThroughMessageExtensions() {
      Message message =
          Message.builder()
              .messageId("msg-1")
              .contextId("ctx-1")
              .role(Message.Role.ROLE_AGENT)
              .parts(List.of(new TextPart("text")))
              .extensions(List.of("https://example.com/ext"))
              .build();

      assertThat(converter.convert(message).extensions())
          .containsExactly("https://example.com/ext");
    }
  }

  @Nested
  class ConvertTask {

    static Stream<Arguments> taskStateTable() {
      return Stream.of(
          arguments(TaskState.TASK_STATE_SUBMITTED, A2aTaskStatus.TaskState.SUBMITTED),
          arguments(TaskState.TASK_STATE_WORKING, A2aTaskStatus.TaskState.WORKING),
          arguments(TaskState.TASK_STATE_INPUT_REQUIRED, A2aTaskStatus.TaskState.INPUT_REQUIRED),
          arguments(TaskState.TASK_STATE_AUTH_REQUIRED, A2aTaskStatus.TaskState.AUTH_REQUIRED),
          arguments(TaskState.TASK_STATE_COMPLETED, A2aTaskStatus.TaskState.COMPLETED),
          arguments(TaskState.TASK_STATE_CANCELED, A2aTaskStatus.TaskState.CANCELED),
          arguments(TaskState.TASK_STATE_FAILED, A2aTaskStatus.TaskState.FAILED),
          arguments(TaskState.TASK_STATE_REJECTED, A2aTaskStatus.TaskState.REJECTED),
          arguments(TaskState.TASK_STATE_UNSPECIFIED, A2aTaskStatus.TaskState.UNKNOWN),
          arguments(null, A2aTaskStatus.TaskState.UNKNOWN));
    }

    @ParameterizedTest
    @MethodSource("taskStateTable")
    void shouldMapEveryTaskState(@Nullable TaskState taskState, A2aTaskStatus.TaskState expected) {
      Task task = createTask("task-1", "ctx-1", taskState);

      A2aTask result = converter.convert(task);

      assertThat(result.status().state()).isEqualTo(expected);
      assertThat(result.id()).isEqualTo("task-1");
      assertThat(result.contextId()).isEqualTo("ctx-1");
      assertThat(result.history()).isEmpty();
    }

    @Test
    void shouldIncludeTaskMetadata() {
      Task task = createTask("task-1", "ctx-1", TaskState.TASK_STATE_COMPLETED);
      when(task.metadata()).thenReturn(Map.of("meta-key", "meta-value"));

      A2aTask result = converter.convert(task);

      assertThat(result.metadata()).containsEntry("meta-key", "meta-value");
    }

    @Test
    void shouldIncludeStatusTimestamp() {
      Task task = createTask("task-1", "ctx-1", TaskState.TASK_STATE_COMPLETED);
      OffsetDateTime timestamp = OffsetDateTime.now(ZoneId.systemDefault());
      TaskStatus status = task.status();
      when(status.timestamp()).thenReturn(timestamp);

      A2aTask result = converter.convert(task);

      assertThat(result.status().timestamp()).isEqualTo(timestamp);
    }

    @Test
    void shouldConvertTaskArtifacts() {
      Task task = createTask("task-1", "ctx-1", TaskState.TASK_STATE_COMPLETED);
      List<Part<?>> parts = List.of(new TextPart("artifact content"));
      List<A2aPart> contents = List.of(textPart("artifact content"));

      Artifact artifact = mock(Artifact.class);
      when(artifact.artifactId()).thenReturn("art-1");
      when(artifact.name()).thenReturn("result.txt");
      when(artifact.description()).thenReturn("Task result");
      when(artifact.metadata()).thenReturn(Map.of("type", "text"));
      when(artifact.parts()).thenReturn(parts);
      when(task.artifacts()).thenReturn(List.of(artifact));

      when(partConverter.convert(parts)).thenReturn(contents);

      A2aTask result = converter.convert(task);

      assertThat(result.artifacts())
          .satisfiesExactly(a2aArtifact -> {
            assertThat(a2aArtifact.artifactId()).isEqualTo("art-1");
            assertThat(a2aArtifact.name()).isEqualTo("result.txt");
            assertThat(a2aArtifact.description()).isEqualTo("Task result");
            assertThat(a2aArtifact.metadata()).containsEntry("type", "text");
            assertThat(a2aArtifact.parts()).isEqualTo(contents);
          });
    }

    @Test
    void shouldHandleMultipleArtifacts() {
      Task task = createTask("task-1", "ctx-1", TaskState.TASK_STATE_COMPLETED);

      Artifact artifact1 = createArtifact("art-1", "file1.txt");
      Artifact artifact2 = createArtifact("art-2", "file2.txt");
      when(task.artifacts()).thenReturn(List.of(artifact1, artifact2));

      List<A2aPart> contents = List.of(textPart("content"));
      when(partConverter.convert(artifact1.parts())).thenReturn(contents);
      when(partConverter.convert(artifact2.parts())).thenReturn(contents);

      A2aTask result = converter.convert(task);

      assertThat(result.artifacts()).hasSize(2);
      assertThat(result.artifacts().get(0).artifactId()).isEqualTo("art-1");
      assertThat(result.artifacts().get(1).artifactId()).isEqualTo("art-2");
    }

    @Test
    void shouldIncludeStatusMessage() {
      Task task = createTask("task-1", "ctx-1", TaskState.TASK_STATE_COMPLETED);
      TaskStatus status = task.status();

      List<A2aPart> messageContents = List.of(textPart("Status update"));

      Message statusMessage =
          Message.builder()
              .messageId("status-msg-1")
              .contextId("ctx-1")
              .role(Message.Role.ROLE_AGENT)
              .parts(List.of(new TextPart("Status update")))
              .build();

      when(status.message()).thenReturn(statusMessage);
      when(partConverter.convert(statusMessage.parts())).thenReturn(messageContents);

      A2aTask result = converter.convert(task);

      assertThat(result.status().message()).isNotNull();
      assertThat(result.status().message().messageId()).isEqualTo("status-msg-1");
      assertThat(result.status().message().parts()).isEqualTo(messageContents);
    }
  }

  @Test
  void shouldConvertSingleHistoryMessage() {
    Task task = createTask("task-h-one", "ctx-h", TaskState.TASK_STATE_COMPLETED);

    Message historyMessage =
        Message.builder()
            .messageId("hist-1")
            .contextId("ctx-h")
            .taskId(task.id())
            .role(Message.Role.ROLE_USER)
            .parts(List.of(new TextPart("History one")))
            .build();

    List<A2aPart> convertedContent = List.of(textPart("History one"));
    when(partConverter.convert(historyMessage.parts())).thenReturn(convertedContent);
    when(task.history()).thenReturn(List.of(historyMessage));

    A2aTask result = converter.convert(task);

    assertThat(result.history())
        .satisfiesExactly(message -> {
          assertThat(message.messageId()).isEqualTo("hist-1");
          assertThat(message.contextId()).isEqualTo("ctx-h");
          assertThat(message.taskId()).isEqualTo("task-h-one");
          assertThat(message.role()).isEqualTo(A2aMessage.Role.USER);
          assertThat(message.parts()).isEqualTo(convertedContent);
        });
  }

  @Test
  void shouldConvertMultipleHistoryMessagesPreservingOrder() {
    Task task = createTask("task-h-multi", "ctx-h", TaskState.TASK_STATE_COMPLETED);

    Message m1 =
        Message.builder()
            .messageId("hist-1")
            .contextId("ctx-h")
            .taskId(task.id())
            .role(Message.Role.ROLE_USER)
            .parts(List.of(new TextPart("First")))
            .build();
    Message m2 =
        Message.builder()
            .messageId("hist-2")
            .contextId("ctx-h")
            .taskId(task.id())
            .role(Message.Role.ROLE_AGENT)
            .parts(List.of(new TextPart("Second")))
            .metadata(Map.of("type", "text"))
            .build();

    when(partConverter.convert(m1.parts())).thenReturn(List.of(textPart("First")));
    when(partConverter.convert(m2.parts())).thenReturn(List.of(textPart("Second")));
    when(task.history()).thenReturn(List.of(m1, m2));

    A2aTask result = converter.convert(task);

    assertThat(result.history())
        .satisfiesExactly(
            message -> {
              assertThat(message.messageId()).isEqualTo("hist-1");
              assertThat(message.contextId()).isEqualTo("ctx-h");
              assertThat(message.taskId()).isEqualTo("task-h-multi");
              assertThat(message.role()).isEqualTo(A2aMessage.Role.USER);
              assertThat(message.parts()).isEqualTo(List.of(textPart("First")));
            },
            message -> {
              assertThat(message.messageId()).isEqualTo("hist-2");
              assertThat(message.contextId()).isEqualTo("ctx-h");
              assertThat(message.taskId()).isEqualTo("task-h-multi");
              assertThat(message.role()).isEqualTo(A2aMessage.Role.AGENT);
              assertThat(message.metadata()).containsEntry("type", "text");
              assertThat(message.parts()).isEqualTo(List.of(textPart("Second")));
            });
  }

  @Nested
  class ConvertAgentCard {

    @Test
    void shouldMirrorTheFullAgentCard() {
      AgentCard agentCard =
          AgentCard.builder()
              .name("Travel agent")
              .description("Books travel")
              .provider(new AgentProvider("Example Org", "https://example.com"))
              .version("1.2.3")
              .documentationUrl("https://example.com/docs")
              .iconUrl("https://example.com/icon.png")
              .capabilities(
                  AgentCapabilities.builder()
                      .streaming(true)
                      .extensions(
                          List.of(
                              new AgentExtension(
                                  "An extension", Map.of("p", 1), true, "https://example.com/ext")))
                      .build())
              .supportedInterfaces(
                  List.of(
                      new AgentInterface(
                          "JSONRPC", "https://agent.example.com", "tenant-1", "1.0")))
              .securitySchemes(securitySchemes())
              .securityRequirements(
                  List.of(new SecurityRequirement(Map.of("oauth", List.of("read")))))
              .defaultInputModes(List.of("text/plain"))
              .defaultOutputModes(List.of("application/json"))
              .skills(
                  List.of(
                      AgentSkill.builder()
                          .id("book")
                          .name("Book")
                          .description("Books a trip")
                          .tags(List.of("travel"))
                          .securityRequirements(
                              List.of(new SecurityRequirement(Map.of("bearer", List.of()))))
                          .build()))
              .signatures(List.of(new AgentCardSignature(Map.of("kid", "k1"), "header", "sig")))
              .build();

      A2aAgentCard result = converter.convert(agentCard);

      assertThat(result)
          .isEqualTo(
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
                                  "https://example.com/ext",
                                  "An extension",
                                  true,
                                  Map.of("p", 1)))))
                  .securitySchemes(expectedSecuritySchemes())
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
                              .securityRequirements(
                                  List.of(
                                      new A2aAgentCard.SecurityRequirement(
                                          Map.of(
                                              "bearer", new A2aAgentCard.StringList(List.of())))))
                              .build()))
                  .signatures(
                      List.of(
                          new A2aAgentCard.AgentCardSignature(
                              "header", "sig", Map.of("kid", "k1"))))
                  .iconUrl("https://example.com/icon.png")
                  .build());
    }

    @SuppressWarnings("NullAway") // the SDK accepts absent optional fields
    private static Map<String, SecurityScheme> securitySchemes() {
      final var schemes = new LinkedHashMap<String, SecurityScheme>();
      schemes.put("bearer", new HTTPAuthSecurityScheme("JWT", "bearer", "Bearer token"));
      schemes.put(
          "key", new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-API-Key", null));
      schemes.put(
          "oauth",
          new OAuth2SecurityScheme(
              new OAuthFlows(
                  new AuthorizationCodeOAuthFlow(
                      "https://idp.example.com/authorize",
                      null,
                      Map.of("read", "Read"),
                      "https://idp.example.com/token",
                      true),
                  new ClientCredentialsOAuthFlow(
                      null, Map.of("read", "Read"), "https://idp.example.com/token"),
                  new DeviceCodeOAuthFlow(
                      "https://idp.example.com/device",
                      "https://idp.example.com/token",
                      null,
                      Map.of())),
              null,
              "https://idp.example.com/.well-known/oauth-authorization-server"));
      schemes.put(
          "oidc",
          new OpenIdConnectSecurityScheme(
              "https://idp.example.com/.well-known/openid-configuration", null));
      schemes.put("mtls", new MutualTLSSecurityScheme("Client certificate"));
      return schemes;
    }

    private static Map<String, A2aSecurityScheme> expectedSecuritySchemes() {
      return Map.of(
          "bearer", new A2aSecurityScheme.HttpAuth("bearer", "JWT", "Bearer token"),
          "key", new A2aSecurityScheme.ApiKey("header", "X-API-Key", null),
          "oauth",
              new A2aSecurityScheme.OAuth2(
                  new A2aSecurityScheme.OAuthFlows(
                      new A2aSecurityScheme.AuthorizationCodeFlow(
                          "https://idp.example.com/authorize",
                          "https://idp.example.com/token",
                          null,
                          Map.of("read", "Read"),
                          true),
                      new A2aSecurityScheme.ClientCredentialsFlow(
                          "https://idp.example.com/token", null, Map.of("read", "Read")),
                      new A2aSecurityScheme.DeviceCodeFlow(
                          "https://idp.example.com/device",
                          "https://idp.example.com/token",
                          null,
                          Map.of())),
                  "https://idp.example.com/.well-known/oauth-authorization-server",
                  null),
          "oidc",
              new A2aSecurityScheme.OpenIdConnect(
                  "https://idp.example.com/.well-known/openid-configuration", null),
          "mtls", new A2aSecurityScheme.MutualTls("Client certificate"));
    }
  }

  private Task createTask(String taskId, String contextId, @Nullable TaskState state) {
    TaskStatus status = mock(TaskStatus.class);
    when(status.state()).thenReturn(state);
    lenient().when(status.message()).thenReturn(null);
    lenient().when(status.timestamp()).thenReturn(null);

    Task task = mock(Task.class);
    lenient().when(task.id()).thenReturn(taskId);
    lenient().when(task.contextId()).thenReturn(contextId);
    lenient().when(task.status()).thenReturn(status);
    lenient().when(task.metadata()).thenReturn(Map.of());
    lenient().when(task.artifacts()).thenReturn(List.of());

    return task;
  }

  private Artifact createArtifact(String id, String name) {
    Artifact artifact = mock(Artifact.class);
    when(artifact.artifactId()).thenReturn(id);
    when(artifact.name()).thenReturn(name);
    when(artifact.parts()).thenReturn(List.of(new TextPart("content")));
    return artifact;
  }
}
