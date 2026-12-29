/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.aws.context.model.request.AcceptCurationProposalOperation;
import io.camunda.connector.aws.context.model.request.AskOperation;
import io.camunda.connector.aws.context.model.request.AwsContextOperation;
import io.camunda.connector.aws.context.model.request.AwsContextRequest;
import io.camunda.connector.aws.context.model.request.CreateChangeSetOperation;
import io.camunda.connector.aws.context.model.request.CreateChangeSetOperation.Action;
import io.camunda.connector.aws.context.model.request.CreateChangeSetOperation.Change;
import io.camunda.connector.aws.context.model.request.ExecuteSqlOperation;
import io.camunda.connector.aws.context.model.request.GetCurationProposalOperation;
import io.camunda.connector.aws.context.model.request.ListCurationProposalsOperation;
import io.camunda.connector.aws.context.model.request.ListCurationProposalsOperation.ProposalStatus;
import io.camunda.connector.aws.context.model.request.RejectCurationProposalOperation;
import io.camunda.connector.aws.context.model.request.SearchOperation;
import io.camunda.connector.aws.context.model.request.TraverseOperation;
import io.camunda.connector.aws.context.model.response.AskResult;
import io.camunda.connector.aws.context.model.response.AuthorizationRequired;
import io.camunda.connector.aws.context.model.response.ChangeSetResult;
import io.camunda.connector.aws.context.model.response.CurationProposal;
import io.camunda.connector.aws.context.model.response.CurationProposalDetails;
import io.camunda.connector.aws.context.model.response.CurationProposalDetails.ProposedChange;
import io.camunda.connector.aws.context.model.response.CurationProposalList;
import io.camunda.connector.aws.context.model.response.Edge;
import io.camunda.connector.aws.context.model.response.SearchResult;
import io.camunda.connector.aws.context.model.response.SqlResult;
import io.camunda.connector.aws.context.model.response.TraverseResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.async.SdkPublisher;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.context.ContextAsyncClient;
import software.amazon.awssdk.services.context.ContextClient;
import software.amazon.awssdk.services.context.model.AcceptCurationProposalRequest;
import software.amazon.awssdk.services.context.model.AcceptCurationProposalResponse;
import software.amazon.awssdk.services.context.model.AccessDeniedException;
import software.amazon.awssdk.services.context.model.AgenticRetrieveStreamOutput;
import software.amazon.awssdk.services.context.model.AgenticRetrieveStreamRequest;
import software.amazon.awssdk.services.context.model.AgenticRetrieveStreamResponse;
import software.amazon.awssdk.services.context.model.AgenticRetrieveStreamResponseHandler;
import software.amazon.awssdk.services.context.model.AnyValue;
import software.amazon.awssdk.services.context.model.ChangeSetOperation;
import software.amazon.awssdk.services.context.model.Citation;
import software.amazon.awssdk.services.context.model.CreateChangeSetRequest;
import software.amazon.awssdk.services.context.model.CreateChangeSetResponse;
import software.amazon.awssdk.services.context.model.CurationProposalSummary;
import software.amazon.awssdk.services.context.model.ExecuteSqlRequest;
import software.amazon.awssdk.services.context.model.ExecuteSqlResponse;
import software.amazon.awssdk.services.context.model.GetCurationProposalRequest;
import software.amazon.awssdk.services.context.model.GetCurationProposalResponse;
import software.amazon.awssdk.services.context.model.ListChangeSetOperationsRequest;
import software.amazon.awssdk.services.context.model.ListChangeSetOperationsResponse;
import software.amazon.awssdk.services.context.model.ListCurationProposalsRequest;
import software.amazon.awssdk.services.context.model.ListCurationProposalsResponse;
import software.amazon.awssdk.services.context.model.MessageRole;
import software.amazon.awssdk.services.context.model.NeighborNode;
import software.amazon.awssdk.services.context.model.PathEdge;
import software.amazon.awssdk.services.context.model.Reference;
import software.amazon.awssdk.services.context.model.RejectCurationProposalRequest;
import software.amazon.awssdk.services.context.model.RejectCurationProposalResponse;
import software.amazon.awssdk.services.context.model.RetrievedContext;
import software.amazon.awssdk.services.context.model.SearchAgentContextRequest;
import software.amazon.awssdk.services.context.model.SearchAgentContextResponse;
import software.amazon.awssdk.services.context.model.SearchAgentContextResultEntity;
import software.amazon.awssdk.services.context.model.SqlColumnMetadata;
import software.amazon.awssdk.services.context.model.SqlRow;
import software.amazon.awssdk.services.context.model.SqlValue;
import software.amazon.awssdk.services.context.model.TraverseAgentContextRequest;
import software.amazon.awssdk.services.context.model.TraverseAgentContextResponse;
import software.amazon.awssdk.services.context.model.TriggeringPolicy;

class AwsContextExecutorTest {

  private static final String CONTEXT_ID = "ctx-1";

  private ContextClient client;
  private ContextAsyncClient asyncClient;
  private AwsContextExecutor executor;

  @BeforeEach
  void setUp() {
    client = mock(ContextClient.class);
    asyncClient = mock(ContextAsyncClient.class);
    executor = new AwsContextExecutor(client, asyncClient);
  }

  /** Makes the async client play the given events through the handler, then complete. */
  private void streamAskEvents(AgenticRetrieveStreamOutput... events) {
    when(asyncClient.agenticRetrieveStream(
            any(AgenticRetrieveStreamRequest.class),
            any(AgenticRetrieveStreamResponseHandler.class)))
        .thenAnswer(invocation -> {
          AgenticRetrieveStreamResponseHandler handler = invocation.getArgument(1);
          handler.responseReceived(AgenticRetrieveStreamResponse.builder().build());
          handler.onEventStream(SdkPublisher.fromIterable(List.of(events)));
          handler.complete();
          return CompletableFuture.completedFuture(null);
        });
  }

  private AgenticRetrieveStreamRequest captureAskRequest() {
    var captor = ArgumentCaptor.forClass(AgenticRetrieveStreamRequest.class);
    verify(asyncClient).agenticRetrieveStream(captor.capture(), any());
    return captor.getValue();
  }

  private Object execute(AwsContextOperation operation) {
    var request = new AwsContextRequest();
    request.setAgentContextId(CONTEXT_ID);
    request.setOperation(operation);
    return executor.execute(request);
  }

  @Nested
  class Search {

    @Test
    void sendsQueryAndMapsItems() {
      when(client.searchAgentContext(any(SearchAgentContextRequest.class)))
          .thenReturn(
              SearchAgentContextResponse.builder()
                  .items(
                      SearchAgentContextResultEntity.builder()
                          .nodeId("term:default-risk")
                          .entityType("NODE")
                          .summary("Probability that a loan defaults")
                          .score(0.92)
                          .properties(Map.of("owner", AnyValue.fromStringValue("Risk")))
                          .build())
                  .nextToken("next")
                  .build());

      var result =
          (SearchResult)
              execute(
                  new SearchOperation("default risk", SearchOperation.SearchType.SEMANTIC, 5, " "));

      var captor = ArgumentCaptor.forClass(SearchAgentContextRequest.class);
      verify(client).searchAgentContext(captor.capture());
      assertThat(captor.getValue().agentContextId()).isEqualTo(CONTEXT_ID);
      assertThat(captor.getValue().query()).isEqualTo("default risk");
      assertThat(captor.getValue().searchTypeAsString()).isEqualTo("SEMANTIC");
      assertThat(captor.getValue().maxResults()).isEqualTo(5);
      assertThat(captor.getValue().nextToken()).isNull();

      assertThat(result.items())
          .containsExactly(
              new SearchResult.Item(
                  "term:default-risk",
                  null,
                  "NODE",
                  "Probability that a loan defaults",
                  0.92,
                  Map.of("owner", "Risk")));
      assertThat(result.nextToken()).isEqualTo("next");
      assertThat(result.authorizationRequired()).isNull();
    }

    @Test
    void defaultsToAutoSearchAndReturnsAuthorizationRequired() {
      when(client.searchAgentContext(any(SearchAgentContextRequest.class)))
          .thenReturn(
              SearchAgentContextResponse.builder()
                  .authorizationRequired(
                      a -> a.authorizationUrl("https://consent").message("Sign in to Confluence"))
                  .build());

      var result = (SearchResult) execute(new SearchOperation("risk", null, null, null));

      var captor = ArgumentCaptor.forClass(SearchAgentContextRequest.class);
      verify(client).searchAgentContext(captor.capture());
      assertThat(captor.getValue().searchTypeAsString()).isEqualTo("AUTO");
      assertThat(result.items()).isEmpty();
      assertThat(result.authorizationRequired())
          .isEqualTo(new AuthorizationRequired("https://consent", "Sign in to Confluence"));
    }
  }

  @Nested
  class Traverse {

    @Test
    void sendsStrategyAndMapsNeighbours() {
      when(client.traverseAgentContext(any(TraverseAgentContextRequest.class)))
          .thenReturn(
              TraverseAgentContextResponse.builder()
                  .items(
                      NeighborNode.builder()
                          .nodeId("rule:weight-by-exposure")
                          .depth(1)
                          .properties(
                              Map.of("name", AnyValue.fromStringValue("Weight by exposure")))
                          .pathEdges(
                              PathEdge.builder()
                                  .edgeId(e ->
                                      e.from("term:default-risk").to("rule:weight-by-exposure"))
                                  .properties(Map.of("type", AnyValue.fromStringValue("HAS_RULE")))
                                  .build())
                          .build())
                  .build());

      var result =
          (TraverseResult)
              execute(
                  new TraverseOperation(
                      "term:default-risk",
                      TraverseOperation.Direction.OUTGOING,
                      2,
                      List.of("HAS_RULE"),
                      100,
                      null));

      var captor = ArgumentCaptor.forClass(TraverseAgentContextRequest.class);
      verify(client).traverseAgentContext(captor.capture());
      var strategy = captor.getValue().traversalStrategy();
      assertThat(captor.getValue().nodeId()).isEqualTo("term:default-risk");
      assertThat(strategy.directionAsString()).isEqualTo("OUTGOING");
      assertThat(strategy.maxDepth()).isEqualTo(2);
      assertThat(strategy.edgeTypes()).containsExactly("HAS_RULE");
      assertThat(captor.getValue().maxResults()).isEqualTo(100);

      assertThat(result.items())
          .containsExactly(
              new TraverseResult.Node(
                  "rule:weight-by-exposure",
                  1,
                  Map.of("name", "Weight by exposure"),
                  List.of(
                      new TraverseResult.PathEdge(
                          new Edge("term:default-risk", "rule:weight-by-exposure"),
                          Map.of("type", "HAS_RULE")))));
    }

    @Test
    void defaultsToBothDirectionsWithoutEdgeTypes() {
      when(client.traverseAgentContext(any(TraverseAgentContextRequest.class)))
          .thenReturn(TraverseAgentContextResponse.builder().build());

      execute(new TraverseOperation("n1", null, null, null, null, null));

      var captor = ArgumentCaptor.forClass(TraverseAgentContextRequest.class);
      verify(client).traverseAgentContext(captor.capture());
      assertThat(captor.getValue().traversalStrategy().directionAsString()).isEqualTo("BOTH");
      assertThat(captor.getValue().traversalStrategy().hasEdgeTypes()).isFalse();
      assertThat(captor.getValue().traversalStrategy().maxDepth()).isEqualTo(1);
    }
  }

  @Nested
  class Ask {

    @Test
    void streamsQuestionAsUserMessageAndMapsFinalResult() {
      streamAskEvents(
          (AgenticRetrieveStreamOutput) AgenticRetrieveStreamOutput.traceEventBuilder().build(),
          (AgenticRetrieveStreamOutput)
              AgenticRetrieveStreamOutput.responseEventBuilder().text("The exposure").build(),
          (AgenticRetrieveStreamOutput)
              AgenticRetrieveStreamOutput.resultBuilder()
                  .answer("The exposure-weighted average risk is 3.1%.")
                  .citations(
                      Citation.builder()
                          .startIndex(0)
                          .endIndex(10)
                          .references(Reference.builder().nodeId("rule:weight-by-exposure").build())
                          .build())
                  .retrievedContext(
                      RetrievedContext.builder()
                          .nodeId("rule:weight-by-exposure")
                          .entityType("NODE")
                          .summary("Weight each loan by exposure")
                          .content(c -> c.text("Use exposure as weight").mimeType("text/plain"))
                          .build())
                  .build());

      var result =
          (AskResult) execute(new AskOperation("What is the average default risk?", "s-1", 3));

      var request = captureAskRequest();
      assertThat(request.agentContextId()).isEqualTo(CONTEXT_ID);
      assertThat(request.messages()).hasSize(1);
      assertThat(request.messages().get(0).role()).isEqualTo(MessageRole.USER);
      assertThat(request.messages().get(0).content())
          .isEqualTo("What is the average default risk?");
      assertThat(request.sessionId()).isEqualTo("s-1");
      assertThat(request.retrievalConfiguration().maxIterations()).isEqualTo(3);

      assertThat(result.answer()).isEqualTo("The exposure-weighted average risk is 3.1%.");
      assertThat(result.citations())
          .containsExactly(
              new AskResult.Citation(
                  0, 10, List.of(new AskResult.Reference("rule:weight-by-exposure", null, null))));
      assertThat(result.retrievedContext())
          .containsExactly(
              new AskResult.RetrievedContext(
                  "rule:weight-by-exposure",
                  null,
                  null,
                  "NODE",
                  "Weight each loan by exposure",
                  "Use exposure as weight",
                  "text/plain"));
    }

    @Test
    void usesAnswerChunksWhenResultHasNoAnswer() {
      streamAskEvents(
          (AgenticRetrieveStreamOutput)
              AgenticRetrieveStreamOutput.responseEventBuilder().text("Risk is ").build(),
          (AgenticRetrieveStreamOutput)
              AgenticRetrieveStreamOutput.responseEventBuilder().text("3.1%.").build(),
          (AgenticRetrieveStreamOutput) AgenticRetrieveStreamOutput.resultBuilder().build());

      var result = (AskResult) execute(new AskOperation("Why?", null, null));

      assertThat(result.answer()).isEqualTo("Risk is 3.1%.");
      var request = captureAskRequest();
      assertThat(request.retrievalConfiguration()).isNull();
      assertThat(request.sessionId()).isNull();
    }

    @Test
    void failsWhenStreamEndsWithoutResult() {
      streamAskEvents(
          (AgenticRetrieveStreamOutput)
              AgenticRetrieveStreamOutput.responseEventBuilder().text("partial").build());

      assertThatThrownBy(() -> execute(new AskOperation("Why?", null, null)))
          .isInstanceOfSatisfying(
              ConnectorException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo("AWS_CONTEXT_ERROR"))
          .hasMessageContaining("without a result");
    }

    @Test
    void mapsStreamErrorEventToConnectorException() {
      when(asyncClient.agenticRetrieveStream(
              any(AgenticRetrieveStreamRequest.class),
              any(AgenticRetrieveStreamResponseHandler.class)))
          .thenReturn(
              CompletableFuture.failedFuture(
                  AccessDeniedException.builder()
                      .awsErrorDetails(
                          AwsErrorDetails.builder()
                              .errorCode("AccessDeniedException")
                              .errorMessage("not authorized to perform: context:AgenticRetrieve")
                              .build())
                      .build()));

      assertThatThrownBy(() -> execute(new AskOperation("Why?", null, null)))
          .isInstanceOfSatisfying(
              ConnectorException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo("AccessDeniedException"))
          .hasMessage("AWS Context error: not authorized to perform: context:AgenticRetrieve");
    }
  }

  @Nested
  class ExecuteSql {

    @Test
    void sendsStatementAndMapsRowsByColumnName() {
      when(client.executeSql(any(ExecuteSqlRequest.class)))
          .thenReturn(
              ExecuteSqlResponse.builder()
                  .columnMetadata(
                      SqlColumnMetadata.builder().name("loan_id").type("VARCHAR").build(),
                      SqlColumnMetadata.builder().name("exposure").type("DOUBLE").build(),
                      SqlColumnMetadata.builder().name("tags").type("ARRAY").build(),
                      SqlColumnMetadata.builder().name("note").type("VARCHAR").build())
                  .rows(
                      SqlRow.builder()
                          .values(
                              SqlValue.fromStringValue("L-1"),
                              SqlValue.fromDoubleValue(2500.5),
                              SqlValue.fromJsonValue("[\"retail\"]"),
                              SqlValue.fromNullValue(true))
                          .build())
                  .build());

      var tableArn = "arn:aws:glue:us-east-1:123456789012:table/lending/loans";
      var result =
          (SqlResult)
              execute(
                  new ExecuteSqlOperation(
                      "conn-1", "SELECT loan_id, exposure FROM loans", List.of(tableArn)));

      var captor = ArgumentCaptor.forClass(ExecuteSqlRequest.class);
      verify(client).executeSql(captor.capture());
      assertThat(captor.getValue().connectionId()).isEqualTo("conn-1");
      assertThat(captor.getValue().query().sql().statement())
          .isEqualTo("SELECT loan_id, exposure FROM loans");
      assertThat(captor.getValue().query().sql().tables().get(0).glueTableArn())
          .isEqualTo(tableArn);

      assertThat(result.columns())
          .extracting(SqlResult.Column::name)
          .containsExactly("loan_id", "exposure", "tags", "note");
      var row = result.rows().get(0);
      assertThat(row).containsEntry("loan_id", "L-1").containsEntry("exposure", 2500.5);
      assertThat(row.get("tags")).isEqualTo(List.of("retail"));
      assertThat(row).containsEntry("note", null);
    }
  }

  @Nested
  class ExecuteSqlDuplicateColumns {

    @Test
    void suffixesRepeatedColumnNames() {
      when(client.executeSql(any(ExecuteSqlRequest.class)))
          .thenReturn(
              ExecuteSqlResponse.builder()
                  .columnMetadata(
                      SqlColumnMetadata.builder().name("id").type("VARCHAR").build(),
                      SqlColumnMetadata.builder().name("id").type("VARCHAR").build(),
                      SqlColumnMetadata.builder().name("id_2").type("VARCHAR").build())
                  .rows(
                      SqlRow.builder()
                          .values(
                              SqlValue.fromStringValue("L-1"),
                              SqlValue.fromStringValue("C-1"),
                              SqlValue.fromStringValue("X-1"))
                          .build())
                  .build());

      var result =
          (SqlResult)
              execute(
                  new ExecuteSqlOperation(
                      "conn-1", "SELECT a.id, b.id, c.id_2 FROM a, b, c", List.of("t")));

      assertThat(result.columns())
          .extracting(SqlResult.Column::name)
          .containsExactly("id", "id_2", "id_2_2");
      assertThat(result.rows().get(0))
          .containsEntry("id", "L-1")
          .containsEntry("id_2", "C-1")
          .containsEntry("id_2_2", "X-1");
    }
  }

  @Nested
  class CreateChangeSet {

    @Test
    void sendsChangesAndReturnsStatus() {
      when(client.createChangeSet(any(CreateChangeSetRequest.class)))
          .thenReturn(
              CreateChangeSetResponse.builder()
                  .id("cs-1")
                  .status("PENDING")
                  .accessControl("NO_ACL")
                  .build());

      var result =
          (ChangeSetResult)
              execute(
                  new CreateChangeSetOperation(
                      List.of(
                          new Change(
                              Action.PUT,
                              null,
                              null,
                              Map.of("nodeType", "BusinessTerm", "name", "Weighted risk")),
                          new Change(
                              Action.DELETE,
                              null,
                              new CreateChangeSetOperation.Edge("a", "b"),
                              null)),
                      "token-1"));

      var captor = ArgumentCaptor.forClass(CreateChangeSetRequest.class);
      verify(client).createChangeSet(captor.capture());
      assertThat(captor.getValue().clientToken()).isEqualTo("token-1");
      var operations = captor.getValue().operations();
      assertThat(operations).hasSize(2);
      assertThat(operations.get(0).type()).isEqualTo(ChangeSetOperation.Type.PUT);
      assertThat(operations.get(0).put().entity()).isNull();
      assertThat(operations.get(0).put().properties())
          .containsEntry("nodeType", AnyValue.fromStringValue("BusinessTerm"));
      assertThat(operations.get(1).type()).isEqualTo(ChangeSetOperation.Type.DELETE);
      assertThat(operations.get(1).delete().entity().edgeId().from()).isEqualTo("a");
      assertThat(operations.get(1).delete().entity().edgeId().to()).isEqualTo("b");

      assertThat(result).isEqualTo(new ChangeSetResult("cs-1", "PENDING", "NO_ACL"));
    }

    @Test
    void rejectsChangeWithBothNodeAndEdge() {
      var change =
          new Change(Action.UPDATE, "n1", new CreateChangeSetOperation.Edge("a", "b"), Map.of());

      assertThatThrownBy(() -> execute(new CreateChangeSetOperation(List.of(change), null)))
          .isInstanceOf(ConnectorInputException.class)
          .hasMessageContaining("not both");
    }

    @Test
    void rejectsChangeWithNeitherNodeNorEdge() {
      var change = new Change(Action.UPDATE, " ", null, Map.of());

      assertThatThrownBy(() -> execute(new CreateChangeSetOperation(List.of(change), null)))
          .isInstanceOf(ConnectorInputException.class)
          .hasMessageContaining("update change needs either a nodeId or an edge");
    }

    @Test
    void sendsEdgeOfPut() {
      when(client.createChangeSet(any(CreateChangeSetRequest.class)))
          .thenReturn(CreateChangeSetResponse.builder().id("cs-3").status("PENDING").build());
      var change =
          new Change(
              Action.PUT,
              null,
              new CreateChangeSetOperation.Edge("a", "b"),
              Map.of("edgeType", "HAS_RULE"));

      execute(new CreateChangeSetOperation(List.of(change), null));

      var captor = ArgumentCaptor.forClass(CreateChangeSetRequest.class);
      verify(client).createChangeSet(captor.capture());
      var put = captor.getValue().operations().get(0).put();
      assertThat(put.entity().edgeId().from()).isEqualTo("a");
      assertThat(put.entity().edgeId().to()).isEqualTo("b");
    }

    @Test
    void rejectsNodeIdOnNodePut() {
      var change = new Change(Action.PUT, "term:x", null, Map.of("nodeType", "BusinessTerm"));

      assertThatThrownBy(() -> execute(new CreateChangeSetOperation(List.of(change), null)))
          .isInstanceOf(ConnectorInputException.class)
          .hasMessageContaining("takes no nodeId");
    }

    @Test
    void passesPropertiesOfDeleteThrough() {
      when(client.createChangeSet(any(CreateChangeSetRequest.class)))
          .thenReturn(CreateChangeSetResponse.builder().id("cs-2").status("PUBLISHED").build());
      var change = new Change(Action.DELETE, "n1", null, Map.of("definition", "old"));

      execute(new CreateChangeSetOperation(List.of(change), ""));

      var captor = ArgumentCaptor.forClass(CreateChangeSetRequest.class);
      verify(client).createChangeSet(captor.capture());
      assertThat(captor.getValue().clientToken()).isNull();
      assertThat(captor.getValue().operations().get(0).delete().properties())
          .containsEntry("definition", AnyValue.fromStringValue("old"));
    }
  }

  @Nested
  class CurationProposals {

    private static final Instant CREATED = Instant.parse("2026-12-14T10:00:00Z");

    private void returnProposal(String accessControl) {
      when(client.getCurationProposal(any(GetCurationProposalRequest.class)))
          .thenReturn(
              GetCurationProposalResponse.builder()
                  .id("p-1")
                  .revisionId("r-2")
                  .title("Add 'weighted default risk'")
                  .status("PENDING_REVIEW")
                  .changeSetId("cs-1")
                  .accessControl(accessControl)
                  .createdAt(CREATED)
                  .triggeringPolicies(TriggeringPolicy.builder().policyId("hold-terms").build())
                  .build());
    }

    private AccessDeniedException accessDenied() {
      return AccessDeniedException.builder()
          .awsErrorDetails(
              AwsErrorDetails.builder()
                  .errorCode("AccessDeniedException")
                  .errorMessage("not allowed to read change set")
                  .build())
          .build();
    }

    @Test
    void getsProposalWithItsChanges() {
      returnProposal("NO_ACL");
      when(client.listChangeSetOperations(any(ListChangeSetOperationsRequest.class)))
          .thenReturn(
              ListChangeSetOperationsResponse.builder()
                  .items(
                      ChangeSetOperation.fromPut(put ->
                          put.entity(e -> e.nodeId("~operations/0"))
                              .properties(
                                  Map.of("nodeType", AnyValue.fromStringValue("BusinessTerm")))),
                      ChangeSetOperation.fromDelete(delete ->
                          delete
                              .entity(e -> e.edgeId(edge -> edge.from("a").to("b")))
                              .properties(
                                  Map.of("edgeType", AnyValue.fromStringValue("HAS_RULE")))))
                  .nextToken("next-1")
                  .build());

      var result =
          (CurationProposalDetails) execute(new GetCurationProposalOperation("p-1", "page-1"));

      var captor = ArgumentCaptor.forClass(ListChangeSetOperationsRequest.class);
      verify(client).listChangeSetOperations(captor.capture());
      assertThat(captor.getValue().changeSetId()).isEqualTo("cs-1");
      assertThat(captor.getValue().nextToken()).isEqualTo("page-1");
      assertThat(captor.getValue().maxResults()).isEqualTo(100);

      assertThat(result.proposal().id()).isEqualTo("p-1");
      assertThat(result.proposal().revisionId()).isEqualTo("r-2");
      assertThat(result.proposal().title()).isEqualTo("Add 'weighted default risk'");
      assertThat(result.proposal().createdAt()).isEqualTo(CREATED);
      assertThat(result.triggeringPolicyIds()).containsExactly("hold-terms");
      assertThat(result.changes())
          .containsExactly(
              new ProposedChange("PUT", "~operations/0", null, Map.of("nodeType", "BusinessTerm")),
              new ProposedChange(
                  "DELETE", null, new Edge("a", "b"), Map.of("edgeType", "HAS_RULE")));
      assertThat(result.changesNextToken()).isEqualTo("next-1");
    }

    @Test
    void returnsProposalWithoutChangesWhenChangeSetIsRestricted() {
      returnProposal("ACL_RESTRICTED");
      when(client.listChangeSetOperations(any(ListChangeSetOperationsRequest.class)))
          .thenThrow(accessDenied());

      var result = (CurationProposalDetails) execute(new GetCurationProposalOperation("p-1", null));

      assertThat(result.proposal().id()).isEqualTo("p-1");
      assertThat(result.changes()).isNull();
    }

    @Test
    void failsWhenChangesAreDeniedWithoutRestriction() {
      returnProposal("NO_ACL");
      when(client.listChangeSetOperations(any(ListChangeSetOperationsRequest.class)))
          .thenThrow(accessDenied());

      assertThatThrownBy(() -> execute(new GetCurationProposalOperation("p-1", null)))
          .isInstanceOfSatisfying(
              ConnectorException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo("AccessDeniedException"));
    }

    @Test
    void listsPendingProposalsByDefault() {
      when(client.listCurationProposals(any(ListCurationProposalsRequest.class)))
          .thenReturn(
              ListCurationProposalsResponse.builder()
                  .items(
                      CurationProposalSummary.builder()
                          .id("p-1")
                          .revisionId("r-1")
                          .title("Add weighted default risk")
                          .status("PENDING_REVIEW")
                          .changeSetId("cs-1")
                          .generatedBy("DIRECT_MODIFICATION")
                          .createdAt(CREATED)
                          .build())
                  .build());

      var result =
          (CurationProposalList) execute(new ListCurationProposalsOperation(null, 10, null));

      var captor = ArgumentCaptor.forClass(ListCurationProposalsRequest.class);
      verify(client).listCurationProposals(captor.capture());
      assertThat(captor.getValue().statusAsString()).isEqualTo("PENDING_REVIEW");
      assertThat(captor.getValue().maxResults()).isEqualTo(10);
      assertThat(result.items())
          .containsExactly(
              new CurationProposal(
                  "p-1",
                  "r-1",
                  "Add weighted default risk",
                  "PENDING_REVIEW",
                  null,
                  "cs-1",
                  "DIRECT_MODIFICATION",
                  CREATED,
                  null,
                  null));
    }

    @Test
    void distinguishesExpiredProposalsFromCuratorRejections() {
      when(client.listCurationProposals(any(ListCurationProposalsRequest.class)))
          .thenReturn(
              ListCurationProposalsResponse.builder()
                  .items(
                      CurationProposalSummary.builder()
                          .status("REJECTED")
                          .statusReasonCode("REQUEST_EXPIRED")
                          .build(),
                      CurationProposalSummary.builder().status("REJECTED").build())
                  .build());

      var result =
          (CurationProposalList)
              execute(new ListCurationProposalsOperation(ProposalStatus.REJECTED, 10, null));

      assertThat(result.items())
          .extracting(CurationProposal::statusReason)
          .containsExactly("REQUEST_EXPIRED", null);
    }

    @Test
    void acceptsProposalWithRevision() {
      when(client.acceptCurationProposal(any(AcceptCurationProposalRequest.class)))
          .thenReturn(
              AcceptCurationProposalResponse.builder()
                  .id("p-1")
                  .revisionId("r-1")
                  .status("PUBLISHING")
                  .build());

      var result =
          (CurationProposal) execute(new AcceptCurationProposalOperation("p-1", "r-1", null));

      var captor = ArgumentCaptor.forClass(AcceptCurationProposalRequest.class);
      verify(client).acceptCurationProposal(captor.capture());
      assertThat(captor.getValue().curationProposalId()).isEqualTo("p-1");
      assertThat(captor.getValue().revisionId()).isEqualTo("r-1");
      assertThat(captor.getValue().agentContextId()).isEqualTo(CONTEXT_ID);
      assertThat(result.status()).isEqualTo("PUBLISHING");
    }

    @Test
    void rejectsProposalAndReturnsStatusReason() {
      when(client.rejectCurationProposal(any(RejectCurationProposalRequest.class)))
          .thenReturn(
              RejectCurationProposalResponse.builder()
                  .id("p-1")
                  .status("REJECTED")
                  .statusReason(r -> r.code("USER_REJECTED").message("Rejected by curator"))
                  .build());

      var result =
          (CurationProposal) execute(new RejectCurationProposalOperation("p-1", "r-1", "t-1"));

      var captor = ArgumentCaptor.forClass(RejectCurationProposalRequest.class);
      verify(client).rejectCurationProposal(captor.capture());
      assertThat(captor.getValue().clientToken()).isEqualTo("t-1");
      assertThat(result.status()).isEqualTo("REJECTED");
      assertThat(result.statusReason()).isEqualTo("Rejected by curator");
    }
  }

  @Test
  void wrapsClientErrorsInConnectorException() {
    when(asyncClient.agenticRetrieveStream(
            any(AgenticRetrieveStreamRequest.class),
            any(AgenticRetrieveStreamResponseHandler.class)))
        .thenReturn(CompletableFuture.failedFuture(SdkClientException.create("Read timed out")));

    assertThatThrownBy(() -> execute(new AskOperation("Why?", null, null)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo("AWS_CONTEXT_ERROR"))
        .hasMessage("AWS Context error: Read timed out");
  }

  @Test
  void mapsAwsErrorCodeToConnectorException() {
    when(client.searchAgentContext(any(SearchAgentContextRequest.class)))
        .thenThrow(
            AccessDeniedException.builder()
                .awsErrorDetails(
                    AwsErrorDetails.builder()
                        .errorCode("AccessDeniedException")
                        .errorMessage("not authorized to perform: context:SearchAgentContext")
                        .build())
                .build());

    assertThatThrownBy(() -> execute(new SearchOperation("risk", null, null, null)))
        .isInstanceOfSatisfying(
            ConnectorException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo("AccessDeniedException"))
        .hasMessage("AWS Context error: not authorized to perform: context:SearchAgentContext");
  }
}
