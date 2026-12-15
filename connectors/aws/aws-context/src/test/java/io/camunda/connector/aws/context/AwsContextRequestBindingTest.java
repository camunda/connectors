/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.aws.context.model.request.AwsContextRequest;
import io.camunda.connector.aws.context.model.request.CreateChangeSetOperation;
import io.camunda.connector.aws.context.model.request.SearchOperation;
import io.camunda.connector.aws.model.impl.AwsAuthentication.AwsStaticCredentialsAuthentication;
import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import io.camunda.connector.validation.impl.DefaultValidationProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AwsContextRequestBindingTest {

  private static final String AUTH =
      """
      "authentication": {"type": "credentials", "accessKey": "{{secrets.AWS_ACCESS_KEY}}", "secretKey": "{{secrets.AWS_SECRET_KEY}}"},
      "configuration": {"region": "us-east-1"},
      """;

  private static AwsContextRequest bind(String json) {
    return OutboundConnectorContextBuilder.create()
        .validation(new DefaultValidationProvider())
        .secret("AWS_ACCESS_KEY", "test-access-key")
        .secret("AWS_SECRET_KEY", "test-secret-key")
        .variables(json)
        .build()
        .bindVariables(AwsContextRequest.class);
  }

  @Test
  void bindsSearchWithSecrets() {
    var request =
        bind(
            "{"
                + AUTH
                + """
                "agentContextId": "ctx-1",
                "operation": {"operationDiscriminator": "search", "query": "loan risk", "searchType": "SEMANTIC", "maxResults": 5}
                }
                """);

    assertThat(request.getAgentContextId()).isEqualTo("ctx-1");
    assertThat(((AwsStaticCredentialsAuthentication) request.getAuthentication()).accessKey())
        .isEqualTo("test-access-key");
    assertThat(request.getOperation())
        .isEqualTo(new SearchOperation("loan risk", SearchOperation.SearchType.SEMANTIC, 5, null));
  }

  @Test
  void bindsChangeSetWithProperties() {
    var request =
        bind(
            "{"
                + AUTH
                + """
                "agentContextId": "ctx-1",
                "operation": {
                  "operationDiscriminator": "createChangeSet",
                  "changes": [
                    {"action": "put", "nodeId": "term:weighted-risk", "properties": {"definition": "Weighted by exposure", "priority": 2}},
                    {"action": "delete", "edge": {"from": "a", "to": "b"}}
                  ]
                }
                }
                """);

    var op = (CreateChangeSetOperation) request.getOperation();
    assertThat(op.changes()).hasSize(2);
    assertThat(op.changes().get(0).action()).isEqualTo(CreateChangeSetOperation.Action.PUT);
    assertThat(op.changes().get(0).properties())
        .containsEntry("definition", "Weighted by exposure")
        .containsEntry("priority", 2);
    assertThat(op.changes().get(1).edge()).isEqualTo(new CreateChangeSetOperation.Edge("a", "b"));
  }

  @Test
  void failsWithoutAgentContextId() {
    assertThatThrownBy(() ->
            bind(
                "{"
                    + AUTH
                    + """
                    "operation": {"operationDiscriminator": "search", "query": "loan risk"}
                    }
                    """))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("agentContextId");
  }

  @Test
  void failsWithoutQuery() {
    assertThatThrownBy(() ->
            bind(
                "{"
                    + AUTH
                    + """
                    "agentContextId": "ctx-1",
                    "operation": {"operationDiscriminator": "search"}
                    }
                    """))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("query");
  }

  @Test
  void failsWithEmptyChanges() {
    assertThatThrownBy(() ->
            bind(
                "{"
                    + AUTH
                    + """
                    "agentContextId": "ctx-1",
                    "operation": {"operationDiscriminator": "createChangeSet", "changes": []}
                    }
                    """))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("changes");
  }

  private static String askWithMaxIterations(int maxIterations) {
    return "{"
        + AUTH
        + """
        "agentContextId": "ctx-1",
        "operation": {"operationDiscriminator": "ask", "question": "Why?", "maxIterations": %d}
        }
        """
            .formatted(maxIterations);
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 50})
  void acceptsMaxIterationsWithinAwsRange(int maxIterations) {
    assertThat(bind(askWithMaxIterations(maxIterations)).getOperation()).isNotNull();
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 51})
  void rejectsMaxIterationsOutsideAwsRange(int maxIterations) {
    assertThatThrownBy(() -> bind(askWithMaxIterations(maxIterations)))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("maxIterations");
  }

  @ParameterizedTest
  @ValueSource(strings = {"-starts-with-hyphen", "has space", "has.dot"})
  void rejectsSessionIdThatAwsRefuses(String sessionId) {
    assertThatThrownBy(() ->
            bind(
                "{"
                    + AUTH
                    + """
                    "agentContextId": "ctx-1",
                    "operation": {"operationDiscriminator": "ask", "question": "Why?", "sessionId": "%s"}
                    }
                    """
                        .formatted(sessionId)))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("sessionId");
  }

  private static String sqlWithTable(String tableArn) {
    return "{"
        + AUTH
        + """
        "agentContextId": "ctx-1",
        "operation": {"operationDiscriminator": "executeSql", "connectionId": "conn-1",
          "statement": "SELECT 1", "tableArns": ["%s"]}
        }
        """
            .formatted(tableArn);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "arn:aws:glue:us-east-1:123456789012:table/lending/loans",
        "arn:aws:glue:eu-west-1:123456789012:table/s3tablescatalog/bucket/ns/loans"
      })
  void acceptsFullyQualifiedGlueTableArns(String tableArn) {
    assertThat(bind(sqlWithTable(tableArn)).getOperation()).isNotNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"loans", "lending.loans", "arn:aws:glue:us-east-1:table/lending/loans"})
  void rejectsTableNamesThatAreNotGlueArns(String tableArn) {
    assertThatThrownBy(() -> bind(sqlWithTable(tableArn)))
        .isInstanceOf(ConnectorInputException.class)
        .hasMessageContaining("Glue table ARN");
  }

  @Test
  void acceptsEmptyOptionalSessionIdAndToken() {
    var request =
        bind(
            "{"
                + AUTH
                + """
                "agentContextId": "ctx-1",
                "operation": {"operationDiscriminator": "ask", "question": "Why?", "sessionId": ""}
                }
                """);

    assertThat(request.getOperation()).isNotNull();
  }
}
