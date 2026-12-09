/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.agentcore.codeinterpreter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.connector.aws.AwsClientSupport;
import io.camunda.connector.aws.agentcore.codeinterpreter.model.response.CodeInterpreterResponse;
import io.camunda.connector.aws.model.impl.AwsAuthentication.AwsStaticCredentialsAuthentication;
import io.camunda.connector.aws.model.impl.AwsBaseRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreAsyncClientBuilder;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClientBuilder;
import software.amazon.awssdk.services.bedrockagentcore.model.ContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeCodeInterpreterRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.StartCodeInterpreterSessionRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.StartCodeInterpreterSessionResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.StopCodeInterpreterSessionRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.StopCodeInterpreterSessionResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.ToolName;

@ExtendWith(MockitoExtension.class)
class BedrockCodeInterpreterConnectorFunctionTest extends BaseTest {

  private static final String V3_VARIABLES =
      """
      {
        "authentication": {
          "type": "credentials",
          "accessKey": "{{secrets.AWS_ACCESS_KEY}}",
          "secretKey": "{{secrets.AWS_SECRET_KEY}}"
        },
        "configuration": {
          "region": "us-east-1"
        },
        "input": {
          "language": "python",
          "code": "print('hello from v3')",
          "codeInterpreterIdentifier": "my.custom.interpreter",
          "sessionTimeout": "PT10M",
          "maxFiles": 1,
          "maxTotalFileSize": 12
        }
      }
      """;

  @Mock private BedrockAgentCoreClient syncClient;

  @Test
  void v3TemplateVariablesRunOneShotAndReturnV3Response() throws Exception {
    when(syncClient.startCodeInterpreterSession(any(StartCodeInterpreterSessionRequest.class)))
        .thenReturn(StartCodeInterpreterSessionResponse.builder().sessionId("sess-v3").build());
    when(syncClient.stopCodeInterpreterSession(any(StopCodeInterpreterSessionRequest.class)))
        .thenReturn(StopCodeInterpreterSessionResponse.builder().build());
    new StreamStub()
        .withExecEvents(resultWithStructured("hello from v3\n", "", 0, 12.5))
        .withListResponses(List.of(), List.of("out.txt"))
        .withReadFile(
            "out.txt",
            ContentBlock.builder()
                .data(SdkBytes.fromUtf8String("file content"))
                .mimeType("text/plain")
                .build(),
            ContentBlock.builder()
                .data(SdkBytes.fromUtf8String("beyond max total size"))
                .mimeType("text/plain")
                .build())
        .install();
    var context = getContextBuilderWithSecrets().variables(V3_VARIABLES).build();

    try (MockedStatic<AwsClientSupport> support = mockClientCreation()) {
      var result = new BedrockCodeInterpreterConnectorFunction().execute(context);

      assertThat(result).isInstanceOf(CodeInterpreterResponse.class);
      var response = (CodeInterpreterResponse) result;
      assertThat(response.files()).hasSize(1);
      var file = response.files().get(0);
      assertThat(file.metadata().getFileName()).isEqualTo("out.txt");
      assertThat(file.metadata().getContentType()).isEqualTo("text/plain");
      assertThat(file.asByteArray()).isEqualTo("file content".getBytes(StandardCharsets.UTF_8));
      assertThat(response)
          .isEqualTo(new CodeInterpreterResponse("hello from v3\n", "", 0, 12.5, List.of(file)));

      var requestCaptor = ArgumentCaptor.forClass(AwsBaseRequest.class);
      support.verify(() ->
          AwsClientSupport.createClient(
              any(BedrockAgentCoreClientBuilder.class), requestCaptor.capture()));
      var request = requestCaptor.getValue();
      assertThat(request.getAuthentication())
          .isEqualTo(
              new AwsStaticCredentialsAuthentication(
                  ActualValue.ACCESS_KEY, ActualValue.SECRET_KEY));
      assertThat(request.getConfiguration().region()).isEqualTo(ActualValue.REGION);
    }

    var startCaptor = ArgumentCaptor.forClass(StartCodeInterpreterSessionRequest.class);
    verify(syncClient).startCodeInterpreterSession(startCaptor.capture());
    assertThat(startCaptor.getValue().codeInterpreterIdentifier())
        .isEqualTo("my.custom.interpreter");
    assertThat(startCaptor.getValue().sessionTimeoutSeconds())
        .isEqualTo((int) Duration.ofMinutes(10).toSeconds());
    assertThat(startCaptor.getValue().name()).isEqualTo("camunda-0");
    verify(syncClient).stopCodeInterpreterSession(any(StopCodeInterpreterSessionRequest.class));
  }

  @Test
  void v3TemplateVariablesReadNoMoreFilesThanMaxFiles() throws Exception {
    when(syncClient.startCodeInterpreterSession(any(StartCodeInterpreterSessionRequest.class)))
        .thenReturn(StartCodeInterpreterSessionResponse.builder().sessionId("sess-v3").build());
    when(syncClient.stopCodeInterpreterSession(any(StopCodeInterpreterSessionRequest.class)))
        .thenReturn(StopCodeInterpreterSessionResponse.builder().build());
    new StreamStub()
        .withExecEvents(resultWithStructured("hello from v3\n", "", 0, 12.5))
        .withListResponses(List.of(), List.of("out.txt", "extra.txt"))
        .withReadFile(
            "out.txt",
            ContentBlock.builder()
                .data(SdkBytes.fromUtf8String("file content"))
                .mimeType("text/plain")
                .build())
        .withReadFile(
            "extra.txt",
            ContentBlock.builder()
                .data(SdkBytes.fromUtf8String("x"))
                .mimeType("text/plain")
                .build())
        .install();
    var context = getContextBuilderWithSecrets().variables(V3_VARIABLES).build();

    try (MockedStatic<AwsClientSupport> ignored = mockClientCreation()) {
      new BedrockCodeInterpreterConnectorFunction().execute(context);
    }

    var invokeCaptor = ArgumentCaptor.forClass(InvokeCodeInterpreterRequest.class);
    verify(asyncClient, times(4)).invokeCodeInterpreter(invokeCaptor.capture(), any());
    assertThat(invokeCaptor.getAllValues())
        .filteredOn(request -> request.name() == ToolName.READ_FILES)
        .extracting(request -> request.arguments().paths())
        .containsExactly(List.of("out.txt"));
  }

  private MockedStatic<AwsClientSupport> mockClientCreation() {
    MockedStatic<AwsClientSupport> support = mockStatic(AwsClientSupport.class);
    support
        .when(() -> AwsClientSupport.createClient(any(BedrockAgentCoreClientBuilder.class), any()))
        .thenReturn(syncClient);
    support
        .when(() ->
            AwsClientSupport.createClient(any(BedrockAgentCoreAsyncClientBuilder.class), any()))
        .thenReturn(asyncClient);
    return support;
  }
}
