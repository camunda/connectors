/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.aws.context.model.request.AcceptCurationProposalOperation;
import io.camunda.connector.aws.context.model.request.AskOperation;
import io.camunda.connector.aws.context.model.request.AwsContextRequest;
import io.camunda.connector.aws.context.model.request.CreateChangeSetOperation;
import io.camunda.connector.aws.context.model.request.ExecuteSqlOperation;
import io.camunda.connector.aws.context.model.request.GetCurationProposalOperation;
import io.camunda.connector.aws.context.model.request.ListCurationProposalsOperation;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import software.amazon.awssdk.core.SdkPojo;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.context.ContextAsyncClient;
import software.amazon.awssdk.services.context.ContextClient;
import software.amazon.awssdk.services.context.model.AcceptCurationProposalRequest;
import software.amazon.awssdk.services.context.model.AccessControl;
import software.amazon.awssdk.services.context.model.AccessDeniedException;
import software.amazon.awssdk.services.context.model.AgenticRetrieveResultEvent;
import software.amazon.awssdk.services.context.model.AgenticRetrieveStreamRequest;
import software.amazon.awssdk.services.context.model.AgenticRetrieveStreamResponseHandler;
import software.amazon.awssdk.services.context.model.AnyValue;
import software.amazon.awssdk.services.context.model.ChangeSetOperation;
import software.amazon.awssdk.services.context.model.ContextException;
import software.amazon.awssdk.services.context.model.CreateChangeSetRequest;
import software.amazon.awssdk.services.context.model.CurationProposalSummary;
import software.amazon.awssdk.services.context.model.EdgeIdentifier;
import software.amazon.awssdk.services.context.model.Entity;
import software.amazon.awssdk.services.context.model.ExecuteSqlRequest;
import software.amazon.awssdk.services.context.model.GetCurationProposalRequest;
import software.amazon.awssdk.services.context.model.ListChangeSetOperationsRequest;
import software.amazon.awssdk.services.context.model.ListCurationProposalsRequest;
import software.amazon.awssdk.services.context.model.Message;
import software.amazon.awssdk.services.context.model.MessageRole;
import software.amazon.awssdk.services.context.model.RejectCurationProposalRequest;
import software.amazon.awssdk.services.context.model.SearchAgentContextRequest;
import software.amazon.awssdk.services.context.model.SqlColumnMetadata;
import software.amazon.awssdk.services.context.model.SqlRow;
import software.amazon.awssdk.services.context.model.SqlTableReference;
import software.amazon.awssdk.services.context.model.TraverseAgentContextRequest;
import software.amazon.awssdk.services.context.model.TriggeringPolicy;

public class AwsContextExecutor {

  static final String DEFAULT_ERROR_CODE = "AWS_CONTEXT_ERROR";

  /** Ask runs for up to 100 seconds on the AWS side; this leaves room for the stream to finish. */
  static final long ASK_TIMEOUT_SECONDS = 150;

  static final int DEFAULT_MAX_DEPTH = 1;

  static final int MAX_CHANGES_PER_PAGE = 100;

  private final ContextClient client;
  private final ContextAsyncClient asyncClient;

  /**
   * @param asyncClient used only by Ask, which streams its answer; may be null for other operations
   */
  public AwsContextExecutor(ContextClient client, ContextAsyncClient asyncClient) {
    this.client = client;
    this.asyncClient = asyncClient;
  }

  public Object execute(AwsContextRequest request) {
    var agentContextId = request.getAgentContextId();
    return call(() ->
        switch (request.getOperation()) {
          case SearchOperation op -> search(agentContextId, op);
          case TraverseOperation op -> traverse(agentContextId, op);
          case AskOperation op -> ask(agentContextId, op);
          case ExecuteSqlOperation op -> executeSql(agentContextId, op);
          case CreateChangeSetOperation op -> createChangeSet(agentContextId, op);
          case ListCurationProposalsOperation op -> listCurationProposals(agentContextId, op);
          case GetCurationProposalOperation op -> getCurationProposal(agentContextId, op);
          case AcceptCurationProposalOperation op -> accept(agentContextId, op);
          case RejectCurationProposalOperation op -> reject(agentContextId, op);
        });
  }

  private SearchResult search(String agentContextId, SearchOperation op) {
    var response =
        client.searchAgentContext(
            SearchAgentContextRequest.builder()
                .agentContextId(agentContextId)
                .query(op.query())
                .searchType(op.searchType() == null ? "AUTO" : op.searchType().name())
                .maxResults(op.maxResults())
                .nextToken(blankToNull(op.nextToken()))
                .build());
    var items =
        response.items().stream()
            .map(item ->
                new SearchResult.Item(
                    item.nodeId(),
                    toEdge(item.edgeId()),
                    item.entityTypeAsString(),
                    item.summary(),
                    item.score(),
                    item.hasProperties() ? AnyValueMapper.toObjects(item.properties()) : Map.of()))
            .toList();
    return new SearchResult(
        items, response.nextToken(), toAuthorizationRequired(response.authorizationRequired()));
  }

  private TraverseResult traverse(String agentContextId, TraverseOperation op) {
    var response =
        client.traverseAgentContext(
            TraverseAgentContextRequest.builder()
                .agentContextId(agentContextId)
                .nodeId(op.nodeId())
                .traversalStrategy(strategy -> {
                  strategy.direction(op.direction() == null ? "BOTH" : op.direction().name());
                  strategy.maxDepth(op.maxDepth() == null ? DEFAULT_MAX_DEPTH : op.maxDepth());
                  if (op.edgeTypes() != null && !op.edgeTypes().isEmpty()) {
                    strategy.edgeTypes(op.edgeTypes());
                  }
                })
                .maxResults(op.maxResults())
                .nextToken(blankToNull(op.nextToken()))
                .build());
    var items =
        response.items().stream()
            .map(node ->
                new TraverseResult.Node(
                    node.nodeId(),
                    node.depth(),
                    node.hasProperties() ? AnyValueMapper.toObjects(node.properties()) : Map.of(),
                    node.pathEdges().stream()
                        .map(edge ->
                            new TraverseResult.PathEdge(
                                toEdge(edge.edgeId()),
                                edge.hasProperties()
                                    ? AnyValueMapper.toObjects(edge.properties())
                                    : Map.of()))
                        .toList()))
            .toList();
    return new TraverseResult(
        items, response.nextToken(), toAuthorizationRequired(response.authorizationRequired()));
  }

  /**
   * Ask uses the streaming operation, because only AgenticRetrieveStream generates an answer.
   * AgenticRetrieve returns the retrieved context alone.
   */
  private AskResult ask(String agentContextId, AskOperation op) {
    var builder =
        AgenticRetrieveStreamRequest.builder()
            .agentContextId(agentContextId)
            .messages(Message.builder().role(MessageRole.USER).content(op.question()).build())
            .sessionId(blankToNull(op.sessionId()));
    if (op.maxIterations() != null) {
      builder.retrievalConfiguration(config -> config.maxIterations(op.maxIterations()));
    }
    var result = new AtomicReference<AgenticRetrieveResultEvent>();
    var answerChunks = new StringBuffer();
    var handler =
        AgenticRetrieveStreamResponseHandler.builder()
            .onEventStream(publisher ->
                publisher.subscribe(event ->
                    event.accept(
                        AgenticRetrieveStreamResponseHandler.Visitor.builder()
                            .onResponseEvent(chunk -> {
                              if (chunk.text() != null) {
                                answerChunks.append(chunk.text());
                              }
                            })
                            .onResult(result::set)
                            .build())))
            .onResponse(ignored -> {})
            .build();
    await(asyncClient.agenticRetrieveStream(builder.build(), handler));
    var response = result.get();
    if (response == null) {
      throw new ConnectorException(
          DEFAULT_ERROR_CODE, "AWS Context error: the Ask stream ended without a result.");
    }
    var answer =
        response.answer() != null && !response.answer().isBlank()
            ? response.answer()
            : blankToNull(answerChunks.toString());
    var citations =
        response.citations().stream()
            .map(citation ->
                new AskResult.Citation(
                    citation.startIndex(),
                    citation.endIndex(),
                    citation.references().stream()
                        .map(reference ->
                            new AskResult.Reference(
                                reference.nodeId(),
                                toEdge(reference.edgeId()),
                                reference.documentId()))
                        .toList()))
            .toList();
    var retrievedContext =
        response.retrievedContext().stream()
            .map(context ->
                new AskResult.RetrievedContext(
                    context.nodeId(),
                    toEdge(context.edgeId()),
                    context.documentId(),
                    context.entityTypeAsString(),
                    context.summary(),
                    context.content() == null ? null : context.content().text(),
                    context.content() == null ? null : context.content().mimeType()))
            .toList();
    return new AskResult(answer, citations, retrievedContext);
  }

  /** Waits for a streaming call, rethrowing AWS errors so that call() maps them. */
  private static void await(CompletableFuture<Void> future) {
    try {
      future.get(ASK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      future.cancel(true);
      throw new ConnectorException(
          DEFAULT_ERROR_CODE,
          "AWS Context error: Ask did not finish within " + ASK_TIMEOUT_SECONDS + " seconds.",
          e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ConnectorException(
          DEFAULT_ERROR_CODE, "AWS Context error: Ask was interrupted.", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      while ((cause instanceof CompletionException || cause instanceof ExecutionException)
          && cause.getCause() != null) {
        cause = cause.getCause();
      }
      if (cause instanceof RuntimeException runtimeException) {
        throw runtimeException;
      }
      throw new ConnectorException(
          DEFAULT_ERROR_CODE, "AWS Context error: " + cause.getMessage(), cause);
    }
  }

  private SqlResult executeSql(String agentContextId, ExecuteSqlOperation op) {
    var response =
        client.executeSql(
            ExecuteSqlRequest.builder()
                .agentContextId(agentContextId)
                .connectionId(op.connectionId())
                .query(query ->
                    query.sql(sql ->
                        sql.statement(op.statement())
                            .tables(
                                op.tableArns().stream()
                                    .map(SqlTableReference::fromGlueTableArn)
                                    .toList())))
                .build());
    var columns = toColumns(response.columnMetadata());
    var rows = response.rows().stream().map(row -> toRow(columns, row)).toList();
    return new SqlResult(columns, rows);
  }

  private static List<SqlResult.Column> toColumns(List<SqlColumnMetadata> metadata) {
    Set<String> used = new HashSet<>();
    return metadata.stream()
        .map(column -> {
          var name = column.name();
          for (int suffix = 2; !used.add(name); suffix++) {
            name = column.name() + "_" + suffix;
          }
          return new SqlResult.Column(name, column.typeAsString());
        })
        .toList();
  }

  private static Map<String, Object> toRow(List<SqlResult.Column> columns, SqlRow row) {
    var values = row.values();
    Map<String, Object> result = new LinkedHashMap<>();
    for (int i = 0; i < values.size(); i++) {
      var name = i < columns.size() ? columns.get(i).name() : "column" + (i + 1);
      result.put(name, AnyValueMapper.toObject(values.get(i)));
    }
    return result;
  }

  private ChangeSetResult createChangeSet(String agentContextId, CreateChangeSetOperation op) {
    var operations = op.changes().stream().map(AwsContextExecutor::toChangeSetOperation).toList();
    var response =
        client.createChangeSet(
            CreateChangeSetRequest.builder()
                .agentContextId(agentContextId)
                .operations(operations)
                .clientToken(blankToNull(op.clientToken()))
                .build());
    return new ChangeSetResult(
        response.id(), response.statusAsString(), response.accessControlAsString());
  }

  static ChangeSetOperation toChangeSetOperation(CreateChangeSetOperation.Change change) {
    var entity = toEntity(change);
    var properties =
        change.properties() == null ? null : AnyValueMapper.toAnyValues(change.properties());
    return switch (change.action()) {
      case PUT -> ChangeSetOperation.fromPut(put -> put.entity(entity).properties(properties));
      case UPDATE ->
          ChangeSetOperation.fromUpdate(update -> update.entity(entity).properties(properties));
      case DELETE ->
          ChangeSetOperation.fromDelete(delete -> delete.entity(entity).properties(properties));
    };
  }

  /**
   * A node put needs no entity: AWS Context builds the node ID from properties.nodeType and the
   * identity properties, and ignores entity.nodeId. Edges, updates and deletes name their target.
   */
  private static Entity toEntity(CreateChangeSetOperation.Change change) {
    var hasNode = change.nodeId() != null && !change.nodeId().isBlank();
    var hasEdge = change.edge() != null;
    if (hasNode && hasEdge) {
      throw new ConnectorInputException(
          "A change can have a nodeId or an edge (from and to), not both.");
    }
    if (change.action() == CreateChangeSetOperation.Action.PUT && !hasEdge) {
      if (hasNode) {
        throw new ConnectorInputException(
            "A put of a node takes no nodeId: AWS Context builds the node ID from"
                + " properties.nodeType and the node's identity properties. Remove nodeId.");
      }
      return null;
    }
    if (!hasNode && !hasEdge) {
      throw new ConnectorInputException(
          "Each "
              + change.action().name().toLowerCase()
              + " change needs either a nodeId or an edge (from and to).");
    }
    return hasNode
        ? Entity.builder().nodeId(change.nodeId()).build()
        : Entity.builder()
            .edgeId(edge -> edge.from(change.edge().from()).to(change.edge().to()))
            .build();
  }

  private CurationProposalList listCurationProposals(
      String agentContextId, ListCurationProposalsOperation op) {
    var response =
        client.listCurationProposals(
            ListCurationProposalsRequest.builder()
                .agentContextId(agentContextId)
                .status(op.status() == null ? "PENDING_REVIEW" : op.status().name())
                .maxResults(op.maxResults())
                .nextToken(blankToNull(op.nextToken()))
                .build());
    var items = response.items().stream().map(AwsContextExecutor::toProposal).toList();
    return new CurationProposalList(items, response.nextToken());
  }

  /**
   * Returns the proposal with the changes it holds, so a curator can see what they approve. The
   * changes come from ListChangeSetOperations, a page of up to 100 at a time. If the change set is
   * ACL_RESTRICTED and the caller may not read it, the proposal is returned without changes.
   */
  private CurationProposalDetails getCurationProposal(
      String agentContextId, GetCurationProposalOperation op) {
    var response =
        client.getCurationProposal(
            GetCurationProposalRequest.builder()
                .agentContextId(agentContextId)
                .curationProposalId(op.curationProposalId())
                .build());
    var policyIds = response.triggeringPolicies().stream().map(TriggeringPolicy::policyId).toList();
    List<ProposedChange> changes = null;
    String changesNextToken = null;
    try {
      var operations =
          client.listChangeSetOperations(
              ListChangeSetOperationsRequest.builder()
                  .agentContextId(agentContextId)
                  .changeSetId(response.changeSetId())
                  .maxResults(MAX_CHANGES_PER_PAGE)
                  .nextToken(blankToNull(op.changesNextToken()))
                  .build());
      changes = operations.items().stream().map(AwsContextExecutor::toProposedChange).toList();
      changesNextToken = operations.nextToken();
    } catch (AccessDeniedException e) {
      if (response.accessControl() != AccessControl.ACL_RESTRICTED) {
        throw e;
      }
    }
    return new CurationProposalDetails(toProposal(response), policyIds, changes, changesNextToken);
  }

  private static ProposedChange toProposedChange(ChangeSetOperation operation) {
    return switch (operation.type()) {
      case PUT -> proposedChange("PUT", operation.put().entity(), operation.put().properties());
      case UPDATE ->
          proposedChange("UPDATE", operation.update().entity(), operation.update().properties());
      case DELETE ->
          proposedChange("DELETE", operation.delete().entity(), operation.delete().properties());
      case UNKNOWN_TO_SDK_VERSION -> new ProposedChange("UNKNOWN", null, null, Map.of());
    };
  }

  private static ProposedChange proposedChange(
      String action, Entity entity, Map<String, AnyValue> properties) {
    return new ProposedChange(
        action,
        entity == null ? null : entity.nodeId(),
        entity == null ? null : toEdge(entity.edgeId()),
        properties == null ? Map.of() : AnyValueMapper.toObjects(properties));
  }

  private CurationProposal accept(String agentContextId, AcceptCurationProposalOperation op) {
    var response =
        client.acceptCurationProposal(
            AcceptCurationProposalRequest.builder()
                .agentContextId(agentContextId)
                .curationProposalId(op.curationProposalId())
                .revisionId(op.revisionId())
                .clientToken(blankToNull(op.clientToken()))
                .build());
    return toProposal(response);
  }

  private CurationProposal reject(String agentContextId, RejectCurationProposalOperation op) {
    var response =
        client.rejectCurationProposal(
            RejectCurationProposalRequest.builder()
                .agentContextId(agentContextId)
                .curationProposalId(op.curationProposalId())
                .revisionId(op.revisionId())
                .clientToken(blankToNull(op.clientToken()))
                .build());
    return toProposal(response);
  }

  /**
   * Maps any of the SDK's proposal shapes (summary, get, accept and reject responses) to the
   * connector's proposal. The SDK has no shared type for them, but they share the same members, so
   * the members are copied by name into a CurationProposalSummary first.
   */
  static CurationProposal toProposal(SdkPojo source) {
    var summary = asSummary(source);
    String reason = summary.statusReasonCodeAsString();
    if (summary.statusReason() != null) {
      reason =
          summary.statusReason().message() != null
              ? summary.statusReason().message()
              : summary.statusReason().codeAsString();
    }
    return new CurationProposal(
        summary.id(),
        summary.revisionId(),
        summary.title(),
        summary.statusAsString(),
        reason,
        summary.changeSetId(),
        summary.generatedByAsString(),
        summary.createdAt(),
        summary.updatedAt(),
        summary.expiresAt());
  }

  private static CurationProposalSummary asSummary(SdkPojo source) {
    if (source instanceof CurationProposalSummary summary) {
      return summary;
    }
    Map<String, Object> values = new HashMap<>();
    source
        .sdkFields()
        .forEach(field -> values.put(field.memberName(), field.getValueOrDefault(source)));
    var builder = CurationProposalSummary.builder();
    builder
        .sdkFields()
        .forEach(field -> {
          if (values.containsKey(field.memberName())) {
            field.set(builder, values.get(field.memberName()));
          }
        });
    return builder.build();
  }

  private static Edge toEdge(EdgeIdentifier edge) {
    return edge == null ? null : new Edge(edge.from(), edge.to());
  }

  private static AuthorizationRequired toAuthorizationRequired(
      software.amazon.awssdk.services.context.model.AuthorizationRequired authorizationRequired) {
    return authorizationRequired == null
        ? null
        : new AuthorizationRequired(
            authorizationRequired.authorizationUrl(), authorizationRequired.message());
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  private static <T> T call(Supplier<T> action) {
    try {
      return action.get();
    } catch (ContextException e) {
      var details = e.awsErrorDetails();
      var code =
          details != null && details.errorCode() != null ? details.errorCode() : DEFAULT_ERROR_CODE;
      var message =
          details != null && details.errorMessage() != null
              ? details.errorMessage()
              : e.getMessage();
      throw new ConnectorException(code, "AWS Context error: " + message, e);
    } catch (SdkClientException e) {
      throw new ConnectorException(DEFAULT_ERROR_CODE, "AWS Context error: " + e.getMessage(), e);
    }
  }
}
