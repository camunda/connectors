/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.runtime.outbound.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.api.error.ConnectorRetryException;
import io.camunda.connector.api.secret.SecretContext;
import io.camunda.connector.api.secret.SecretProvider;
import io.camunda.connector.runtime.core.outbound.ConnectorResult;
import io.camunda.connector.runtime.core.secret.SecretFilter;
import io.camunda.connector.runtime.core.secret.SecretFilter.Secret;
import io.camunda.connector.runtime.core.secret.SecretLookupRefusedException;
import io.camunda.connector.runtime.core.secret.SecretNotAvailableException;
import io.camunda.connector.runtime.core.secret.SecretReferenceResolver;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

/**
 * Secrets are masked out of error output by re-resolving them, so this handler has to resolve
 * against the same scope {@code JobHandlerContext} used when it substituted them. If the two
 * disagree, a secret resolved for one engine would not be recognized here and would leak into the
 * error payload verbatim.
 */
class OutboundConnectorExceptionHandlerTest {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private final SecretProvider secretProvider = mock(SecretProvider.class);
  private final List<String> requestedKeys = new ArrayList<>();
  private final OutboundConnectorExceptionHandler handler =
      new OutboundConnectorExceptionHandler(secretProvider);

  private static ActivatedJob jobOnEngine(String physicalTenantId) {
    var job = mock(ActivatedJob.class);
    var variables = "{\"token\": \"{{secrets.FOO}}\"}";
    when(job.getVariables()).thenReturn(variables);
    when(job.getVariablesAsType(ObjectNode.class)).thenReturn(readTree(variables));
    when(job.getTenantId()).thenReturn("my-tenant");
    when(job.getBpmnProcessId()).thenReturn("my-process");
    when(job.getPhysicalTenantId()).thenReturn(physicalTenantId);
    when(job.getProcessInstanceKey()).thenReturn(20L);
    when(job.getRootProcessInstanceKey()).thenReturn(10L);
    return job;
  }

  private static ObjectNode readTree(String json) {
    try {
      return (ObjectNode) OBJECT_MAPPER.readTree(json);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private SecretContext captureSecretContext() {
    var captor = ArgumentCaptor.forClass(SecretContext.class);
    verify(secretProvider, atLeastOnce()).fetchAll(any(), captor.capture());
    // Whether it takes one read or two, every one of them has to use the scope the input was
    // substituted with: a secret resolved for one engine is not recognized when re-read for
    // another.
    assertThat(captor.getAllValues()).containsOnly(captor.getValue());
    return captor.getValue();
  }

  @Test
  void manageConnectorJobHandlerException_resolvesSecretsAgainstTheJobsPhysicalTenant() {
    var job = jobOnEngine("engine-1");
    when(secretProvider.fetchAll(any(), any())).thenReturn(List.of("secret-value"));

    handler.manageConnectorJobHandlerException(
        new RuntimeException("boom"),
        job,
        Duration.ofSeconds(1),
        SecretFilter.allowAll(),
        List.of());

    assertThat(captureSecretContext())
        .isEqualTo(new SecretContext("my-tenant", "my-process", "engine-1", 20L, 10L));
  }

  @Test
  void manageConnectorJobHandlerException_failsWithoutRetryWhenSecretsCannotBeFetchedAtAll() {
    // a provider that refuses every lookup (e.g. legacy resolution switched off) throws for the
    // masking fetch too; retrying will not change that, so this must not be treated as transient
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(new ConnectorInputException("secret 'FOO' was not resolved"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retries()).isZero();
  }

  @Test
  void manageConnectorJobHandlerException_retriesNormallyWhenFetchingSecretsFailsTransiently() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("timed out"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retries()).isEqualTo(2);
  }

  @Test
  void manageConnectorJobHandlerException_retriesWhenTheClusterCouldNotBeReached() {
    // The central-store fallback raises this when the resolve command itself failed, as opposed to
    // the cluster answering that it does not hold the name. Nothing is known about the input, so
    // the job has to keep its remaining attempts — which is exactly what the type is chosen for.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(
            new SecretReferenceResolver.SecretResolutionFailedException(1, "TimeoutException"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retries()).isEqualTo(2);
  }

  @Test
  void manageConnectorJobHandlerException_keepsTheOriginalErrorFatalWhenMaskingFailsTransiently() {
    // The two failures are independent: the job's own can be permanent while reading the values to
    // redact it merely times out. Classifying from the masking failure alone would hand a job that
    // can never bind its remaining attempts back.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("timed out"));

    var result =
        handler.manageConnectorJobHandlerException(
            new ConnectorInputException("secret 'FOO' is not available"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retries()).isZero();
  }

  @Test
  void manageConnectorJobHandlerException_publishesTheReasonTheAllowListCouldNotBeRead() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);

    var result =
        handler.manageConnectorJobHandlerException(
            new SecretAllowListUnavailableException(
                "Error retrieving secret keys for element 'Activity_1' in process definition key 42"
                    + " (io.camunda.client.api.command.ProblemException)"),
            job,
            null,
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception())
        .hasMessageContaining("Activity_1")
        .hasMessageContaining("ProblemException");
    assertThat(result.retries()).isEqualTo(2);
    assertThat(result.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
    verifyNoInteractions(secretProvider);
  }

  @ParameterizedTest
  @MethodSource("modelBackoffs")
  void manageConnectorJobHandlerException_backsOffTheAllowListReadWhateverTheModelAsksFor(
      Duration modelBackoff) {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);

    var result =
        handler.manageConnectorJobHandlerException(
            new SecretAllowListUnavailableException("lookup failed"),
            job,
            modelBackoff,
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
    assertThat(result.retries()).isEqualTo(2);
  }

  private static Stream<Duration> modelBackoffs() {
    return Stream.of(
        null, Duration.ZERO, Duration.ofSeconds(-1), Duration.ofSeconds(30), Duration.ofMinutes(1));
  }

  @Test
  void manageConnectorJobHandlerException_keepsTheModelsBackoffForOtherMaskingFailures() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("timed out"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(30),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retryBackoff()).isEqualTo(Duration.ofSeconds(30));
  }

  @Test
  void manageConnectorJobHandlerException_publishesTheAllowListFailureRaisedByTheMaskingRead() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    SecretFilter unreadableAllowList =
        name -> {
          throw new SecretAllowListUnavailableException(
              "Error retrieving secret keys for element 'Activity_1'");
        };

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"), job, null, unreadableAllowList, List.of());

    assertThat(result.exception()).hasMessageContaining("Activity_1");
    assertThat(result.retries()).isEqualTo(2);
    assertThat(result.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  void handleFinalResultException_resolvesSecretsAgainstTheJobsPhysicalTenant() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(1);
    when(secretProvider.fetchAll(any(), any())).thenReturn(List.of("secret-value"));

    handler.handleFinalResultException(
        new RuntimeException("boom"), job, SecretFilter.allowAll(), List.of());

    assertThat(captureSecretContext())
        .isEqualTo(new SecretContext("my-tenant", "my-process", "engine-1", 20L, 10L));
  }

  @Test
  void handleFinalResultException_reportsAnErrorWhenTheMaskingFetchFails() {
    // The only caller is already inside a catch block, and an exception leaving here escapes it:
    // the job would then be neither completed nor failed, sitting until its activation timeout
    // hands it to another worker, which re-runs a connector that has already run. So a masking
    // fetch that fails has to come back as a result, not as a throw.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(new ConnectorInputException("secret 'FOO' was not resolved"));

    var result =
        handler.handleFinalResultException(
            new RuntimeException("boom"), job, SecretFilter.allowAll(), List.of());

    assertThat(result).isNotNull();
    assertThat(result.retries()).isZero();
  }

  @Test
  void handleFinalResultException_withholdsTheOriginalMessageWhenItCannotBeMasked() {
    // Nothing to mask with means the original message cannot be shown: it may hold a resolved
    // secret, and these variables are visible to anyone who can see the process instance.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("timed out"));

    var result =
        handler.handleFinalResultException(
            new RuntimeException("failed talking to https://api?key=super-secret"),
            job,
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.responseValue().toString()).doesNotContain("super-secret");
  }

  @Test
  void handleFinalResultException_logsTheFailureOnlyAfterRedaction() {
    // The runtime log is a third channel, alongside the payload and the incident message. A
    // connector was handed resolved secrets, so its error message can carry one back; logging it
    // on the way in would put in the log exactly what the other two channels redact.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenReturn(List.of("super-secret"));

    var logged =
        logsOf(() ->
            handler.handleFinalResultException(
                new RuntimeException("failed talking to https://api?key=super-secret"),
                job,
                SecretFilter.allowAll(),
                List.of()));

    assertThat(logged).noneMatch(message -> message.contains("super-secret"));
    assertThat(logged).anyMatch(message -> message.contains("***"));
  }

  @Test
  void handleFinalResultException_logsOnlyTheTypeWhenTheMessageCannotBeRedacted() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenThrow(new RuntimeException("timed out"));

    var logged =
        logsOf(() ->
            handler.handleFinalResultException(
                new RuntimeException("failed talking to https://api?key=super-secret"),
                job,
                SecretFilter.allowAll(),
                List.of()));

    assertThat(logged).noneMatch(message -> message.contains("super-secret"));
    assertThat(logged).anyMatch(message -> message.contains("java.lang.RuntimeException"));
  }

  @Test
  void aFailedMaskingFetchIsNeverLoggedEither() {
    // A provider writes its own message, and it can carry secret material: AbstractSecretProvider
    // folds a Jackson failure into one, and a bundle that parses as a non-object puts the value it
    // could not coerce into the coercion error.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(
            new RuntimeException(
                "Could not resolve secrets: MismatchedInputException: Cannot construct instance of"
                    + " `java.util.LinkedHashMap` from String value ('super-secret')"));

    var logged =
        logsOf(() ->
            handler.manageConnectorJobHandlerException(
                new RuntimeException("boom"),
                job,
                Duration.ofSeconds(1),
                SecretFilter.allowAll(),
                List.of()));

    assertThat(logged).noneMatch(message -> message.contains("super-secret"));
    assertThat(logged).anyMatch(message -> message.contains("java.lang.RuntimeException"));
  }

  @Test
  void aRefusalTheRuntimeWroteItselfKeepsItsMessageInTheLog() {
    // Withholding arbitrary provider text is not a reason to withhold text written to be read: a
    // refusal names the setting an operator has to change, and a type name alone does not.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(new SecretLookupRefusedException("Legacy secret resolution is switched off"));

    var logged =
        logsOf(() ->
            handler.manageConnectorJobHandlerException(
                new RuntimeException("boom"),
                job,
                Duration.ofSeconds(1),
                SecretFilter.allowAll(),
                List.of()));

    assertThat(logged)
        .anyMatch(message -> message.contains("Legacy secret resolution is switched off"));
  }

  @Test
  void masksALongerSecretThatStartsWithAShorterOne() {
    // Replacing the shorter value first would leave the longer one unmatched and publish its
    // remainder: "x" before "xSUPERSECRET" turns the message into "***SUPERSECRET".
    var job = jobNaming("{\"a\": \"{{secrets.SHORT}}\", \"b\": \"{{secrets.LONG}}\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("SHORT", "x", "LONG", "xSUPERSECRET"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected xSUPERSECRET"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(requestedKeys).containsExactly("SHORT", "LONG");
    assertThat(result.exception().getMessage()).isEqualTo("api rejected ***");
  }

  @Test
  void anEmptySecretValueDoesNotCorruptTheMessage() {
    // Replacing "" matches at every position, so a provider answering with one would rewrite the
    // whole message into separators rather than redact anything.
    var job = jobNaming("{\"a\": \"{{secrets.BLANK}}\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("BLANK", ""));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected the request"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception().getMessage()).isEqualTo("api rejected the request");
  }

  @Test
  void aJobDeclaringNoSecretNeverReachesAProvider() {
    // fetchAll is overridable, and one that refuses every batch would otherwise withhold the error
    // message of a job that had nothing to redact in the first place.
    var job = jobNaming("{\"a\": \"nothing to resolve here\"}");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(new RuntimeException("store unavailable"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected the request"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    verifyNoInteractions(secretProvider);
    assertThat(result.exception().getMessage()).isEqualTo("api rejected the request");
    assertThat(result.retries()).isEqualTo(2);
  }

  /**
   * Every message this handler logs while {@code action} runs, formatted as it would be written.
   */
  private static List<String> logsOf(Runnable action) {
    var logger = (Logger) LoggerFactory.getLogger(OutboundConnectorExceptionHandler.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      action.run();
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
    return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
  }

  @Test
  void withholdsTheMessageWhenTheMaskingReReadComesBackShort() {
    // A legacy name the input declares must have resolved when the input was bound —
    // SecretHandler's
    // replacer throws otherwise — so one missing now means the secret was removed, or access
    // revoked, while the connector ran. Redacting with what did come back would publish the one
    // that did not in the clear.
    var job = jobNaming("{\"a\": \"{{secrets.FOO}}\", \"b\": \"secrets.BAR\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("FOO", "foo-value"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected bar-value and foo-value"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.responseValue().toString()).doesNotContain("bar-value");
    assertThat(result.exception().getMessage()).doesNotContain("bar-value");
    // Not the input's fault, so the job keeps its remaining attempts.
    assertThat(result.retries()).isEqualTo(2);
    // A count is publishable; it is not something a secret store told this runtime.
    assertThat(result.exception().getMessage()).contains("1 of the 2 legacy secrets");
  }

  @Test
  void publishesTheMessageWhenTheJobFailedBecauseThatSecretHasNoValue() {
    // The one case where a name the input declares is expected back empty: substitution itself
    // threw, so the input never carried BAR's value and there is nothing of it to redact. The
    // message is the replacer's own and names the secret an operator has to go and create —
    // withholding it would replace the answer with a description of the question.
    var job = jobNaming("{\"a\": \"{{secrets.FOO}}\", \"b\": \"secrets.BAR\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("FOO", "foo-value"));

    var result =
        handler.manageConnectorJobHandlerException(
            new SecretNotAvailableException(new Secret("BAR", List.of("b"))),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception().getMessage())
        .isEqualTo("Secret with name 'BAR' is not available");
    assertThat(result.retries()).isZero();
  }

  @Test
  void redactsEveryValueWhenTheMaskingReReadIsComplete() {
    var job = jobNaming("{\"a\": \"{{secrets.FOO}}\", \"b\": \"secrets.BAR\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("FOO", "foo-value", "BAR", "bar-value"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected bar-value and foo-value"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception().getMessage()).isEqualTo("api rejected *** and ***");
  }

  @Test
  void aSecretOccurringAtSeveralPathsIsLookedUpOnlyOnce() {
    // Secret now carries fieldPath, so TOKEN at three different paths is three distinct Secret
    // values; the re-read must still collapse them into a single provider lookup by name rather
    // than fetching the same secret once per path it occurs at.
    var job =
        jobNaming(
            "{\"a\": \"{{secrets.TOKEN}}\", \"b\": \"{{secrets.TOKEN}}\", \"c\":"
                + " \"{{secrets.TOKEN}}\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("TOKEN", "token-value"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected token-value everywhere"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(requestedKeys).containsExactly("TOKEN");
    assertThat(result.exception().getMessage()).isEqualTo("api rejected *** everywhere");
  }

  @Test
  void doesNotWithholdTheMessageBecauseALegacyProviderDoesNotHoldANewFormReference() {
    // camunda.secrets.DB is resolved by the cluster, never by a legacy provider, so it must not be
    // asked for here at all -- a name declared only in the new form must not authorize resolving
    // that same name as a legacy secret, since the two are separate stores (this is also why
    // requestedKeys must not contain "DB": if it were requested and this provider held a value
    // under that name for an unrelated reason, it would leak into a message this filter never
    // authorized it to redact into).
    var job = jobNaming("{\"a\": \"{{secrets.FOO}}\", \"b\": \"camunda.secrets.DB\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("FOO", "foo-value"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected foo-value"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(requestedKeys).containsExactly("FOO");
    assertThat(result.exception().getMessage()).isEqualTo("api rejected ***");
  }

  @Test
  void doesNotWithholdTheMessageBecauseTheReadOfTheNewFormFailed() {
    // Every legacy name read back, and the new-form read could not have held a value the connector
    // did: the reference is still in the variables, so the engine never substituted it and what the
    // connector was handed is the placeholder text. Letting that read's failure propagate would
    // withhold the message over a fetch that had nothing to contribute.
    var job = jobNaming("{\"a\": \"{{secrets.FOO}}\", \"b\": \"camunda.secrets.DB\"}");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenAnswer(invocation -> {
          List<String> keys = invocation.getArgument(0);
          if (keys.contains("DB")) {
            throw new RuntimeException("cluster unreachable");
          }
          return List.of("foo-value");
        });

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected foo-value"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception().getMessage()).isEqualTo("api rejected ***");
    assertThat(result.retries()).isEqualTo(2);
  }

  @Test
  void publishesTheMessageWhenOnlyTheNewFormNameIsRefused() {
    // Legacy resolution switched off, and a job that names no legacy secret: it bound without ever
    // asking a legacy provider for anything, so the refusal is for a name that cost this job
    // nothing. Withholding the message would report a setting the job never depended on, and the
    // refusal being a ConnectorInputException would raise a permanent incident over a masking read.
    var job = jobNaming("{\"b\": \"camunda.secrets.DB\"}");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenAnswer(invocation -> {
          List<String> keys = invocation.getArgument(0);
          if (keys.isEmpty()) {
            return List.of();
          }
          throw new SecretLookupRefusedException(
              "Legacy secret resolution is disabled"
                  + " (camunda.connector.secret-resolver.legacy.mode=OFF)");
        });

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected the request"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception().getMessage()).isEqualTo("api rejected the request");
    assertThat(result.retries()).isEqualTo(2);
  }

  @Test
  void masksAReferenceWrittenWithSpaceInsideTheBraces() {
    // The name the store holds is FOO, and that is the name replacement looked up when it
    // substituted the value, so it is the name this re-read has to ask for.
    var job = jobNaming("{\"a\": \"{{ secrets.FOO }}\"}");
    when(job.getRetries()).thenReturn(3);
    holdingOnly(Map.of("FOO", "foo-value"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("api rejected foo-value"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(requestedKeys).containsExactly("FOO");
    assertThat(result.exception().getMessage()).isEqualTo("api rejected ***");
  }

  private static ActivatedJob jobNaming(String variables) {
    var job = mock(ActivatedJob.class);
    when(job.getVariables()).thenReturn(variables);
    when(job.getVariablesAsType(ObjectNode.class)).thenReturn(readTree(variables));
    when(job.getTenantId()).thenReturn("my-tenant");
    when(job.getBpmnProcessId()).thenReturn("my-process");
    when(job.getPhysicalTenantId()).thenReturn("engine-1");
    return job;
  }

  /**
   * Answers like the {@link SecretProvider#fetchAll} default over a store holding {@code values}.
   */
  private void holdingOnly(Map<String, String> values) {
    when(secretProvider.fetchAll(any(), any()))
        .thenAnswer(invocation -> {
          List<String> keys = invocation.getArgument(0);
          requestedKeys.addAll(keys);
          return keys.stream().map(values::get).filter(java.util.Objects::nonNull).toList();
        });
  }

  @Test
  void aFailedMaskingFetchIsNeverItselfPublished() {
    // The fetch failure is no safer to publish than the message it was meant to help redact: a
    // provider or client error can echo a response body from the secret store. Nothing built from
    // it can be masked either, since the redaction list is empty by definition on this path.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(new RuntimeException("store replied: {\"token\":\"super-secret\"}"));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    // Both channels: the payload becomes process variables, and the message becomes the incident
    // message that prepareFailJobCommand sends to Zeebe.
    assertThat(result.responseValue().toString()).doesNotContain("super-secret");
    assertThat(result.exception().getMessage()).doesNotContain("super-secret");
    // The class name is what an operator needs, and carries no request or response data.
    assertThat(result.exception().getMessage()).contains("java.lang.RuntimeException");
  }

  @Test
  void aRuntimeAuthoredDiagnosticSurvivesTheMaskingFailure() {
    // Under OFF the operator's fix is to change the model, and the setting plus the form that
    // replaced it is the whole diagnostic. It is authored by the runtime, not taken from a
    // provider, so withholding arbitrary provider text is no reason to withhold this.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(
            new SecretLookupRefusedException(
                "Legacy secret resolution is disabled"
                    + " (camunda.connector.secret-resolver.legacy.mode=OFF); secret 'FOO' was not"
                    + " resolved. Reference secrets as camunda.secrets.<name> instead."));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.exception().getMessage())
        .contains("camunda.connector.secret-resolver.legacy.mode=OFF")
        .contains("camunda.secrets.<name>");
    // Still a permanent input error: the model has to change, so retrying cannot help.
    assertThat(result.retries()).isZero();
  }

  @Test
  void aFailedMaskingFetchDoesNotPublishItsOwnErrorVariables() {
    // exceptionToMap copies a ConnectorException's variables and code into the payload. On this
    // path it would copy them with an empty redaction list, publishing unmasked exactly the data
    // the branch exists to withhold.
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any()))
        .thenThrow(
            new ConnectorException(
                "PROVIDER_CODE",
                "lookup rejected",
                null,
                Map.of("response", "credential super-secret was rejected")));

    var result =
        handler.manageConnectorJobHandlerException(
            new RuntimeException("boom"),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.responseValue().toString())
        .doesNotContain("super-secret")
        .doesNotContain("PROVIDER_CODE");
  }

  @Test
  void handleFinalResultException_masksASecretScopedToTheJobsEngine() {
    // the payoff of scoping correctly: this provider only knows the secret under engine-1, so
    // resolving with the wrong physical tenant leaves the value unmasked in the error payload
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(1);
    SecretProvider engineScopedProvider =
        new SecretProvider() {
          @Override
          public String getSecret(String name, SecretContext context) {
            return "FOO".equals(name) && "engine-1".equals(context.physicalTenantId())
                ? "super-secret"
                : null;
          }
        };

    var result =
        new OutboundConnectorExceptionHandler(engineScopedProvider)
            .handleFinalResultException(
                new RuntimeException("failed talking to https://api?key=super-secret"),
                job,
                SecretFilter.allowAll(),
                List.of());

    assertThat(result.responseValue().toString()).doesNotContain("super-secret");
  }

  /**
   * The error message was already masked, but the error variables are copied straight off the
   * original exception. For HTTP connectors those carry the whole response body and headers, so an
   * API that echoes a rejected credential back used to publish the resolved secret as a process
   * variable.
   */
  @Test
  void errorVariables_maskSecretsNestedInAnHttpResponseBody() {
    var errorVariables =
        Map.<String, Object>of(
            "response",
            Map.of(
                "headers",
                Map.of("www-authenticate", "Bearer error=\"invalid_token super-secret\""),
                "body",
                Map.of("errors", List.of(Map.of("detail", "token super-secret is not valid")))));

    var masked = maskedErrorVariables(errorVariables);

    assertThat(masked.toString()).doesNotContain("super-secret").contains("***");
  }

  @Test
  void errorVariables_maskSecretsUsedAsMapKeys() {
    var masked = maskedErrorVariables(Map.of("super-secret", "harmless"));

    assertThat(masked).containsOnlyKeys("***");
  }

  @Test
  void errorVariables_ofARetryExceptionArePublishedAndMasked() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(3);
    when(secretProvider.fetchAll(any(), any())).thenReturn(List.of("super-secret"));

    var result =
        handler.manageConnectorJobHandlerException(
            ConnectorRetryException.builder()
                .errorCode("503")
                .message("Service unavailable")
                .errorVariables(Map.of("response", Map.of("body", "token super-secret rejected")))
                .retries(0)
                .build(),
            job,
            Duration.ofSeconds(1),
            SecretFilter.allowAll(),
            List.of());

    assertThat(result.retries()).isZero();
    assertThat(error(result))
        .containsEntry("code", "503")
        .containsEntry("variables", Map.of("response", Map.of("body", "token *** rejected")));
  }

  /** Processes branch on these, so rewriting them into strings would change behaviour. */
  @Test
  void errorVariables_leaveNonStringLeavesUntouched() {
    var errorVariables = new HashMap<String, Object>();
    errorVariables.put("status", 401);
    errorVariables.put("retryable", false);
    errorVariables.put("body", null);

    var masked = maskedErrorVariables(errorVariables);

    assertThat(masked).containsEntry("status", 401).containsEntry("retryable", false);
    assertThat(masked).containsKey("body");
    assertThat(masked.get("body")).isNull();
  }

  /** Error variables are supplied by connector authors, so a container may contain itself. */
  @Test
  void errorVariables_terminateOnSelfReferencingContainers() {
    var errorVariables = new HashMap<String, Object>();
    errorVariables.put("detail", "token super-secret rejected");
    errorVariables.put("self", errorVariables);

    var masked = maskedErrorVariables(errorVariables);

    assertThat(masked).containsEntry("detail", "token *** rejected");
    assertThat(masked).containsEntry("self", "[circular reference]");
  }

  /**
   * BPMN error boundary events match on the error code, so masking it would silently stop the error
   * from being caught. Codes come from HTTP statuses and connector-authored constants, not from
   * remote payloads.
   */
  @Test
  void errorCode_isNotMasked() {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(1);
    when(secretProvider.fetchAll(any(), any())).thenReturn(List.of("401"));

    var result =
        handler.handleFinalResultException(
            new ConnectorException("401", "Unauthorized"), job, SecretFilter.allowAll(), List.of());

    assertThat(error(result)).containsEntry("code", "401");
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> maskedErrorVariables(Map<String, Object> errorVariables) {
    var job = jobOnEngine("engine-1");
    when(job.getRetries()).thenReturn(1);
    when(secretProvider.fetchAll(any(), any())).thenReturn(List.of("super-secret"));

    var result =
        handler.handleFinalResultException(
            new ConnectorException("401", "Unauthorized", null, errorVariables),
            job,
            SecretFilter.allowAll(),
            List.of());

    return (Map<String, Object>) error(result).get("variables");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> error(ConnectorResult.ErrorResult result) {
    return (Map<String, Object>) ((Map<String, Object>) result.responseValue()).get("error");
  }
}
