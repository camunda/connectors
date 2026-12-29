/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.bedrock.codeinterpreter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.aws.AwsClientSupport;
import io.camunda.connector.aws.model.impl.AwsAuthentication.AwsDefaultCredentialsChainAuthentication;
import io.camunda.connector.aws.model.impl.AwsBaseConfiguration;
import io.camunda.connector.aws.model.impl.AwsBaseRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreAsyncClient;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreClient;
import software.amazon.awssdk.services.bedrockagentcore.model.CodeInterpreterResult;
import software.amazon.awssdk.services.bedrockagentcore.model.CodeInterpreterSessionStatus;
import software.amazon.awssdk.services.bedrockagentcore.model.ConflictException;
import software.amazon.awssdk.services.bedrockagentcore.model.ContentBlockType;
import software.amazon.awssdk.services.bedrockagentcore.model.InputContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeCodeInterpreterRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeCodeInterpreterResponseHandler;
import software.amazon.awssdk.services.bedrockagentcore.model.ResourceNotFoundException;
import software.amazon.awssdk.services.bedrockagentcore.model.TaskStatus;
import software.amazon.awssdk.services.bedrockagentcore.model.ToolArguments;
import software.amazon.awssdk.services.bedrockagentcore.model.ToolName;
import software.amazon.awssdk.services.bedrockagentcore.model.ToolResultStructuredContent;
import software.amazon.awssdk.services.bedrockagentcore.model.ValidationException;

/**
 * Pins the AWS Bedrock AgentCore Code Interpreter behavior that the sandbox protocol relies on. See
 * the section "Measured AgentCore behavior" in {@code
 * connectors/agentic-ai/docs/architecture/sandbox-protocol.md}. Each test pins one fact. A failing
 * test means AWS or the SDK changed and the protocol page needs a review.
 *
 * <p><b>This class starts paid AWS sessions.</b> It runs only when {@value #REGION_VARIABLE} names
 * a region. The AWS default credentials chain supplies the credentials:
 *
 * <pre>
 * AGENTCORE_MEASUREMENT_REGION=us-east-1 ./mvnw test \
 *     -pl connectors/aws/aws-bedrock-codeinterpreter -Dtest=AgentCoreSandboxBehaviorTest
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "AGENTCORE_MEASUREMENT_REGION", matches = ".+")
class AgentCoreSandboxBehaviorTest {

  static final String REGION_VARIABLE = "AGENTCORE_MEASUREMENT_REGION";

  private static final String INTERPRETER = "aws.codeinterpreter.v1";
  private static final int SESSION_TIMEOUT_SECONDS = 300;
  private static final long INVOKE_TIMEOUT_SECONDS = 180;
  private static final long MIB = 1024L * 1024;
  private static final String HELLO = "echo hello";

  private static BedrockAgentCoreClient syncClient;
  private static BedrockAgentCoreAsyncClient asyncClient;

  private final Set<String> sessions = ConcurrentHashMap.newKeySet();

  @BeforeAll
  static void createClients() {
    var request = new AwsBaseRequest();
    request.setAuthentication(new AwsDefaultCredentialsChainAuthentication());
    request.setConfiguration(new AwsBaseConfiguration(System.getenv(REGION_VARIABLE), null));
    syncClient = AwsClientSupport.createClient(BedrockAgentCoreClient.builder(), request);
    asyncClient = AwsClientSupport.createClient(BedrockAgentCoreAsyncClient.builder(), request);
  }

  @AfterAll
  static void closeClients() {
    if (syncClient != null) {
      syncClient.close();
    }
    if (asyncClient != null) {
      asyncClient.close();
    }
  }

  @AfterEach
  void stopTrackedSessions() {
    RuntimeException failure = null;
    for (var sessionId : List.copyOf(sessions)) {
      try {
        stop(sessionId);
      } catch (ConflictException alreadyTerminated) {
        sessions.remove(sessionId);
      } catch (RuntimeException e) {
        if (failure == null) {
          failure = e;
        } else {
          failure.addSuppressed(e);
        }
      }
    }
    if (failure != null) {
      throw failure;
    }
  }

  @Test
  void clientTokenNeedsAtLeast33Characters() {
    rejectedWith(
        () -> startSession(token(32), "token-32", SESSION_TIMEOUT_SECONDS),
        ValidationException.class,
        400,
        "length greater than or equal to 33");

    assertThat(startSession(token(33), "token-33", SESSION_TIMEOUT_SECONDS)).isNotBlank();
    assertThat(startSession(token(64), "token-sha", SESSION_TIMEOUT_SECONDS)).isNotBlank();
  }

  @Test
  void sameTokenAndSameParametersReturnTheSameSession() {
    var token = token(40);
    var first = startSession(token, "same", SESSION_TIMEOUT_SECONDS);

    assertThat(startSession(token, "same", SESSION_TIMEOUT_SECONDS)).isEqualTo(first);
  }

  @Test
  void sameTokenWithOtherParametersIsRejectedWithConflict() {
    var token = token(40);
    startSession(token, "first", SESSION_TIMEOUT_SECONDS);

    rejectedWith(
        () -> startSession(token, "other", SESSION_TIMEOUT_SECONDS - 60),
        ConflictException.class,
        409,
        "Same client token used with different request parameters");
  }

  @Test
  void parallelCreatesWithOneTokenReturnOneSession() throws Exception {
    var threads = 5;
    var token = token(40);
    var latch = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(threads);
    try {
      List<Future<String>> futures = new ArrayList<>();
      for (var i = 0; i < threads; i++) {
        futures.add(
            pool.submit(() -> {
              latch.await();
              return startSession(token, "parallel", SESSION_TIMEOUT_SECONDS);
            }));
      }
      latch.countDown();
      var ids = new ArrayList<String>();
      for (var future : futures) {
        ids.add(future.get(INVOKE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
      }

      assertThat(ids).hasSize(threads).doesNotContainNull().containsOnly(ids.get(0));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void sameTokenAfterStopReturnsTheStoppedSession() {
    var token = token(40);
    var sessionId = startSession(token, "after-stop", SESSION_TIMEOUT_SECONDS);
    stop(sessionId);

    assertThat(startSession(token, "after-stop", SESSION_TIMEOUT_SECONDS)).isEqualTo(sessionId);
  }

  @Test
  void callsToStoppedSessionAreRejectedAsNotActive() {
    var sessionId = newSession("stopped");
    stop(sessionId);

    assertNotActive(sessionId);
    assertThat(sessionStatus(sessionId)).isEqualTo(CodeInterpreterSessionStatus.TERMINATED);
    rejectedWith(() -> stop(sessionId), ConflictException.class, 409, "already terminated");
  }

  @Test
  void callToUnknownSessionIsRejectedAsNotFound() {
    var sessionId = newSession("unknown");

    rejectedWith(
        () -> run(lookalike(sessionId), HELLO), ResourceNotFoundException.class, 404, "not found");
  }

  @Test
  void sessionExpiresAfterItsTimeout() throws Exception {
    var token = token(40);
    var sessionId = startSession(token, "expiry", 60);

    var deadline = System.nanoTime() + Duration.ofMinutes(3).toNanos();
    while (sessionStatus(sessionId) != CodeInterpreterSessionStatus.TERMINATED
        && System.nanoTime() < deadline) {
      Thread.sleep(10_000);
    }

    assertThat(sessionStatus(sessionId)).isEqualTo(CodeInterpreterSessionStatus.TERMINATED);
    rejectedWith(() -> run(sessionId, HELLO), ValidationException.class, 400, "is not active");
    assertThat(stop(sessionId)).isEqualTo(sessionId);
    assertThat(startSession(token, "expiry", 60)).isEqualTo(sessionId);
  }

  @Test
  void stopTaskCancelsRunningCommand() throws Exception {
    var sessionId = newSession("stop-task");
    var taskId = startTask(sessionId, "for i in $(seq 30); do echo $i; sleep 1; done");

    var running = awaitWorking(sessionId, taskId);
    assertThat(running.stdout()).isNullOrEmpty();

    stopTask(sessionId, taskId);
    var stopped = awaitFinalTask(sessionId, taskId, Duration.ofSeconds(30));
    assertThat(stopped.taskStatus()).isEqualTo(TaskStatus.CANCELED);
    assertThat(stopped.stdout()).isNullOrEmpty();

    var processes = run(sessionId, "ps -eo args | grep -c '[s]eq 30' || true");
    assertThat(structured(processes).stdout().trim()).isEqualTo("0");
  }

  @Test
  void stopTaskKillsCommandThatIgnoresSigterm() throws Exception {
    var sessionId = newSession("sigterm");
    var taskId = startTask(sessionId, "trap '' TERM; sleep 30; echo done");

    awaitWorking(sessionId, taskId);
    Thread.sleep(2_000);
    stopTask(sessionId, taskId);

    var stopped = awaitFinalTask(sessionId, taskId, Duration.ofSeconds(30));
    assertThat(stopped.taskStatus()).isEqualTo(TaskStatus.FAILED);
    assertThat(stopped.exitCode()).isEqualTo(137);
    assertThat(isError(sessionId, taskId)).isTrue();
  }

  @Test
  void commandWithExitZeroMergesBothStreamsIntoStdout() throws Exception {
    var sessionId = newSession("exit-zero");
    var taskId = startTask(sessionId, "echo out1; echo err1 >&2");

    var done = awaitFinalTask(sessionId, taskId, Duration.ofSeconds(30));

    assertThat(done.taskStatus()).isEqualTo(TaskStatus.COMPLETED);
    assertThat(done.stdout()).contains("out1", "err1");
    assertThat(done.stderr()).isNullOrEmpty();
  }

  @Test
  void commandWithNonZeroExitMergesBothStreamsIntoStderr() throws Exception {
    var sessionId = newSession("exit-three");
    var taskId = startTask(sessionId, "echo out1; echo err1 >&2; exit 3");

    var done = awaitFinalTask(sessionId, taskId, Duration.ofSeconds(30));

    assertThat(done.taskStatus()).isEqualTo(TaskStatus.FAILED);
    assertThat(done.exitCode()).isEqualTo(3);
    assertThat(done.stderr()).contains("out1", "err1");
    assertThat(done.stdout()).isNullOrEmpty();
    assertThat(isError(sessionId, taskId)).isTrue();
  }

  @Test
  void outputOf50000CharactersComesBackInFull() throws Exception {
    var sessionId = newSession("output-50k");
    var taskId = startTask(sessionId, outputCommand(50_000));

    var done = awaitFinalTask(sessionId, taskId, Duration.ofSeconds(60));

    assertThat(done.stdout()).isEqualTo("a".repeat(50_000));
  }

  @Test
  void outputOf25MibFailsInTheClientAndSessionStaysReady() throws Exception {
    var sessionId = newSession("output-25m");
    var taskId = startTask(sessionId, outputCommand(25 * MIB));

    assertThatThrownBy(() -> awaitFinalTask(sessionId, taskId, Duration.ofMinutes(2)))
        .isInstanceOf(SdkClientException.class)
        .hasMessageContaining("Illegal payload size");
    assertThat(sessionStatus(sessionId)).isEqualTo(CodeInterpreterSessionStatus.READY);
  }

  @Test
  void writeToNestedPathCreatesTheParents() {
    var sessionId = newSession("nested");

    write(sessionId, "src/nested/main.py", "print('hi')".getBytes(StandardCharsets.UTF_8));

    var cat = run(sessionId, "cat src/nested/main.py");
    assertThat(structured(cat).stdout()).contains("print('hi')");
  }

  @Test
  void writeToAbsolutePathIsRejected() {
    var sessionId = newSession("absolute");

    var results = write(sessionId, "/tmp/probe-absolute.txt", "x".getBytes(StandardCharsets.UTF_8));

    assertThat(results).allMatch(r -> Boolean.TRUE.equals(r.isError()));
    assertThat(text(results)).contains("path traversal");
  }

  @Test
  void readOf8MibReturnsAllBytes() {
    var sessionId = newSession("read-8m");
    run(sessionId, outputCommand(8 * MIB) + " > f.bin");

    var results = read(sessionId, "f.bin");

    assertThat(results).hasSize(1);
    var block = results.get(0).content().get(0);
    assertThat(block.type()).isEqualTo(ContentBlockType.RESOURCE);
    assertThat(block.resource().blob().asByteArray()).isEqualTo(bytesOfA(8 * MIB));
  }

  @Test
  void writeOf8MibStoresAllBytes() {
    var sessionId = newSession("write-8m");
    var bytes = bytesOfA(8 * MIB);

    write(sessionId, "w.bin", bytes);

    var block = read(sessionId, "w.bin").get(0).content().get(0);
    assertThat(block.resource().blob().asByteArray()).isEqualTo(bytes);
  }

  @Test
  void readOf16MibFailsInTheClientAndSessionStaysReady() {
    var sessionId = newSession("read-16m");
    run(sessionId, "head -c " + 16 * MIB + " /dev/urandom > f.bin");

    assertThatThrownBy(() -> read(sessionId, "f.bin"))
        .isInstanceOf(SdkClientException.class)
        .rootCause()
        .hasMessageContaining("exceeds the maximum allowed");
    assertThat(sessionStatus(sessionId)).isEqualTo(CodeInterpreterSessionStatus.READY);
  }

  @Test
  void readOfMissingPathIsAnErrorResult() {
    var sessionId = newSession("read-missing");
    run(sessionId, "mkdir -p probe-directory");

    var missing = read(sessionId, "does-not-exist.txt");
    var directory = read(sessionId, "probe-directory");

    assertThat(missing).allMatch(r -> Boolean.TRUE.equals(r.isError()));
    assertThat(text(missing)).contains("not found");
    assertThat(directory).allMatch(r -> Boolean.TRUE.equals(r.isError()));
    assertThat(text(directory)).contains("is not a file");
  }

  private void assertNotActive(String sessionId) {
    var content = InputContentBlock.builder().path("a.txt").text("x").build();
    var write = ToolArguments.builder().content(content).build();
    var read = ToolArguments.builder().paths("a.txt").build();
    for (ThrowingCallable call :
        new ThrowingCallable[] {
          () -> run(sessionId, HELLO),
          () -> invoke(sessionId, ToolName.WRITE_FILES, write),
          () -> invoke(sessionId, ToolName.READ_FILES, read)
        }) {
      rejectedWith(call, ValidationException.class, 400, "is not active");
    }
  }

  private static void rejectedWith(
      ThrowingCallable call,
      Class<? extends AwsServiceException> type,
      int status,
      String message) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            type,
            e -> {
              assertThat(e.statusCode()).isEqualTo(status);
              assertThat(e.getMessage()).contains(message);
            });
  }

  private String startSession(String token, String name, int timeoutSeconds) {
    var sessionId =
        syncClient
            .startCodeInterpreterSession(r ->
                r.codeInterpreterIdentifier(INTERPRETER)
                    .name(name)
                    .sessionTimeoutSeconds(timeoutSeconds)
                    .clientToken(token))
            .sessionId();
    sessions.add(sessionId);
    return sessionId;
  }

  private String newSession(String name) {
    return startSession(token(40), name, SESSION_TIMEOUT_SECONDS);
  }

  private String stop(String sessionId) {
    var stopped =
        syncClient
            .stopCodeInterpreterSession(
                r -> r.codeInterpreterIdentifier(INTERPRETER).sessionId(sessionId))
            .sessionId();
    sessions.remove(sessionId);
    return stopped;
  }

  private CodeInterpreterSessionStatus sessionStatus(String sessionId) {
    return syncClient
        .getCodeInterpreterSession(
            r -> r.codeInterpreterIdentifier(INTERPRETER).sessionId(sessionId))
        .status();
  }

  private List<CodeInterpreterResult> run(String sessionId, String command) {
    return invoke(sessionId, ToolName.EXECUTE_COMMAND, commandArguments(command));
  }

  private String startTask(String sessionId, String command) {
    var results = invoke(sessionId, ToolName.START_COMMAND_EXECUTION, commandArguments(command));
    return structured(results).taskId();
  }

  private ToolResultStructuredContent getTask(String sessionId, String taskId) {
    return structured(invoke(sessionId, ToolName.GET_TASK, taskArguments(taskId)));
  }

  private void stopTask(String sessionId, String taskId) {
    invoke(sessionId, ToolName.STOP_TASK, taskArguments(taskId));
  }

  private ToolResultStructuredContent awaitFinalTask(
      String sessionId, String taskId, Duration timeout) throws InterruptedException {
    var deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      var task = getTask(sessionId, taskId);
      if (task.taskStatus() != TaskStatus.SUBMITTED && task.taskStatus() != TaskStatus.WORKING) {
        return task;
      }
      Thread.sleep(1_000);
    }
    throw new AssertionError("Task " + taskId + " has no final status after " + timeout);
  }

  private ToolResultStructuredContent awaitWorking(String sessionId, String taskId)
      throws InterruptedException {
    var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
    while (System.nanoTime() < deadline) {
      var task = getTask(sessionId, taskId);
      if (task.taskStatus() == TaskStatus.WORKING) {
        return task;
      }
      assertThat(task.taskStatus()).isEqualTo(TaskStatus.SUBMITTED);
      Thread.sleep(500);
    }
    throw new AssertionError("Task " + taskId + " is not WORKING after 30 seconds");
  }

  private boolean isError(String sessionId, String taskId) {
    return invoke(sessionId, ToolName.GET_TASK, taskArguments(taskId)).stream()
        .anyMatch(r -> Boolean.TRUE.equals(r.isError()));
  }

  private List<CodeInterpreterResult> write(String sessionId, String path, byte[] bytes) {
    var block = InputContentBlock.builder().path(path).blob(SdkBytes.fromByteArray(bytes)).build();
    return invoke(sessionId, ToolName.WRITE_FILES, ToolArguments.builder().content(block).build());
  }

  private List<CodeInterpreterResult> read(String sessionId, String path) {
    return invoke(sessionId, ToolName.READ_FILES, ToolArguments.builder().paths(path).build());
  }

  @SuppressWarnings("FutureReturnValueIgnored")
  private List<CodeInterpreterResult> invoke(
      String sessionId, ToolName toolName, ToolArguments arguments) {
    var request =
        InvokeCodeInterpreterRequest.builder()
            .codeInterpreterIdentifier(INTERPRETER)
            .sessionId(sessionId)
            .name(toolName)
            .arguments(arguments)
            .build();
    var results = new ArrayList<CodeInterpreterResult>();
    var handler =
        InvokeCodeInterpreterResponseHandler.builder()
            .onEventStream(publisher ->
                publisher.subscribe(event ->
                    event.accept(
                        InvokeCodeInterpreterResponseHandler.Visitor.builder()
                            .onResult(results::add)
                            .build())))
            .onResponse(ignored -> {})
            .build();
    var future = asyncClient.invokeCodeInterpreter(request, handler);
    try {
      future.get(INVOKE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      return results;
    } catch (ExecutionException e) {
      if (e.getCause() instanceof RuntimeException cause) {
        throw cause;
      }
      throw new IllegalStateException(e.getCause());
    } catch (TimeoutException e) {
      future.cancel(true);
      throw new IllegalStateException("Invoke of " + toolName + " timed out", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private static ToolResultStructuredContent structured(List<CodeInterpreterResult> results) {
    return results.stream()
        .map(CodeInterpreterResult::structuredContent)
        .filter(Objects::nonNull)
        .findFirst()
        .orElseThrow(() -> new AssertionError("No structured content in " + results));
  }

  private static String text(List<CodeInterpreterResult> results) {
    return results.stream()
        .flatMap(r -> r.content().stream())
        .map(block -> block.text())
        .filter(Objects::nonNull)
        .collect(Collectors.joining("\n"));
  }

  private static ToolArguments commandArguments(String command) {
    return ToolArguments.builder().command(command).build();
  }

  private static ToolArguments taskArguments(String taskId) {
    return ToolArguments.builder().taskId(taskId).build();
  }

  private static byte[] bytesOfA(long length) {
    var bytes = new byte[(int) length];
    Arrays.fill(bytes, (byte) 'a');
    return bytes;
  }

  private static String outputCommand(long characters) {
    return "head -c " + characters + " /dev/zero | tr '\\0' 'a'";
  }

  private static String token(int length) {
    var token = new StringBuilder();
    while (token.length() < length) {
      token.append(UUID.randomUUID().toString().replace("-", ""));
    }
    return token.substring(0, length);
  }

  private static String lookalike(String sessionId) {
    var last = sessionId.charAt(sessionId.length() - 1);
    var other =
        Character.isDigit(last)
            ? (last == '0' ? '1' : '0')
            : Character.isUpperCase(last) ? (last == 'A' ? 'B' : 'A') : (last == 'a' ? 'b' : 'a');
    return sessionId.substring(0, sessionId.length() - 1) + other;
  }
}
