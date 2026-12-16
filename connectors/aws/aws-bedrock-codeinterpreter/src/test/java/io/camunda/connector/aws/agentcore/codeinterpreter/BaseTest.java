/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.agentcore.codeinterpreter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import io.camunda.connector.validation.impl.DefaultValidationProvider;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.mockito.Mock;
import software.amazon.awssdk.core.async.SdkPublisher;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreAsyncClient;
import software.amazon.awssdk.services.bedrockagentcore.model.CodeInterpreterResult;
import software.amazon.awssdk.services.bedrockagentcore.model.CodeInterpreterStreamOutput;
import software.amazon.awssdk.services.bedrockagentcore.model.ContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeCodeInterpreterRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeCodeInterpreterResponseHandler;
import software.amazon.awssdk.services.bedrockagentcore.model.ToolName;
import software.amazon.awssdk.services.bedrockagentcore.model.ToolResultStructuredContent;

public abstract class BaseTest {

  @Mock protected BedrockAgentCoreAsyncClient asyncClient;

  protected interface ActualValue {
    String ACCESS_KEY = "test-access-key";
    String SECRET_KEY = "test-secret-key";
    String REGION = "us-east-1";
    String CODE = "print('hello world')";
  }

  protected interface SecretsConstant {
    String ACCESS_KEY = "AWS_ACCESS_KEY";
    String SECRET_KEY = "AWS_SECRET_KEY";
  }

  protected static OutboundConnectorContextBuilder getContextBuilderWithSecrets() {
    return OutboundConnectorContextBuilder.create()
        .validation(new DefaultValidationProvider())
        .secret(SecretsConstant.ACCESS_KEY, ActualValue.ACCESS_KEY)
        .secret(SecretsConstant.SECRET_KEY, ActualValue.SECRET_KEY);
  }

  // --- Streaming test helpers ---

  /**
   * Builds a {@link CodeInterpreterResult} with a populated {@link ToolResultStructuredContent} so
   * the executor's event-stream parser can accumulate stdout/stderr/exitCode/executionTime.
   */
  protected static CodeInterpreterResult resultWithStructured(
      String stdout, String stderr, Integer exitCode, Double executionTime) {
    return CodeInterpreterResult.builder()
        .structuredContent(
            ToolResultStructuredContent.builder()
                .stdout(stdout)
                .stderr(stderr)
                .exitCode(exitCode)
                .executionTime(executionTime)
                .build())
        .build();
  }

  /**
   * Wraps a list of {@link CodeInterpreterResult}s as an {@link SdkPublisher} of {@link
   * CodeInterpreterStreamOutput} events, using the SDK's {@code resultBuilder()} so that {@code
   * event.accept(visitor)} dispatches to {@code visitResult}. Delivery is synchronous so assertions
   * made after {@code executor.execute(...)} see all events.
   */
  protected static SdkPublisher<CodeInterpreterStreamOutput> toPublisher(
      List<CodeInterpreterResult> results) {
    var events = new ArrayList<CodeInterpreterStreamOutput>();
    for (var r : results) {
      events.add(
          CodeInterpreterStreamOutput.resultBuilder()
              .content(r.content())
              .structuredContent(r.structuredContent())
              .isError(r.isError())
              .build());
    }
    return SdkPublisher.fromIterable(events);
  }

  /**
   * Fluent builder for routing {@code asyncClient.invokeCodeInterpreter(...)} calls by {@link
   * ToolName}. One instance represents the scripted responses for a single {@code
   * executor.execute(...)} invocation.
   */
  public class StreamStub {
    List<CodeInterpreterResult> execEvents = List.of();
    public final Deque<List<CodeInterpreterResult>> listResponseEvents = new ArrayDeque<>();
    final Map<String, List<CodeInterpreterResult>> readResponseEvents = new HashMap<>();
    final Map<String, Throwable> readFailures = new HashMap<>();

    public StreamStub withExecEvents(CodeInterpreterResult... events) {
      execEvents = List.of(events);
      return this;
    }

    /** Declares the results of successive listFiles calls (pre-execution, post-execution). */
    public StreamStub withListResponses(List<String> before, List<String> after) {
      listResponseEvents.add(
          List.of(CodeInterpreterResult.builder().content(toNameBlocks(before)).build()));
      listResponseEvents.add(
          List.of(CodeInterpreterResult.builder().content(toNameBlocks(after)).build()));
      return this;
    }

    public StreamStub withReadFile(String path, ContentBlock... blocks) {
      readResponseEvents.put(
          path, List.of(CodeInterpreterResult.builder().content(List.of(blocks)).build()));
      return this;
    }

    public StreamStub withReadFileFailure(String path, Throwable cause) {
      readFailures.put(path, cause);
      return this;
    }

    private List<ContentBlock> toNameBlocks(List<String> names) {
      return names.stream().map(n -> ContentBlock.builder().name(n).build()).toList();
    }

    public void install() {
      // ensure defaults so the executor never gets null-streamed if a test omits something
      if (listResponseEvents.isEmpty()) {
        listResponseEvents.add(List.of());
        listResponseEvents.add(List.of());
      }
      when(asyncClient.invokeCodeInterpreter(
              any(InvokeCodeInterpreterRequest.class),
              any(InvokeCodeInterpreterResponseHandler.class)))
          .thenAnswer(inv -> {
            InvokeCodeInterpreterRequest req = inv.getArgument(0);
            InvokeCodeInterpreterResponseHandler handler = inv.getArgument(1);
            List<CodeInterpreterResult> results;
            if (req.name() == ToolName.EXECUTE_CODE) {
              results = execEvents;
            } else if (req.name() == ToolName.LIST_FILES) {
              results = listResponseEvents.isEmpty() ? List.of() : listResponseEvents.poll();
            } else if (req.name() == ToolName.READ_FILES) {
              var path = req.arguments().paths().get(0);
              if (readFailures.containsKey(path)) {
                return CompletableFuture.failedFuture(readFailures.get(path));
              }
              results = readResponseEvents.getOrDefault(path, List.of());
            } else {
              results = List.of();
            }
            handler.onEventStream(toPublisher(results));
            return CompletableFuture.completedFuture(null);
          });
    }
  }
}
