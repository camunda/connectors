/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.camunda.connector.generator.java.annotation.TemplateDiscriminatorProperty;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "operationDiscriminator")
@JsonSubTypes({
  @JsonSubTypes.Type(value = SearchOperation.class, name = "search"),
  @JsonSubTypes.Type(value = TraverseOperation.class, name = "traverse"),
  @JsonSubTypes.Type(value = AskOperation.class, name = "ask"),
  @JsonSubTypes.Type(value = ExecuteSqlOperation.class, name = "executeSql"),
  @JsonSubTypes.Type(value = CreateChangeSetOperation.class, name = "createChangeSet"),
  @JsonSubTypes.Type(value = ListCurationProposalsOperation.class, name = "listCurationProposals"),
  @JsonSubTypes.Type(value = GetCurationProposalOperation.class, name = "getCurationProposal"),
  @JsonSubTypes.Type(
      value = AcceptCurationProposalOperation.class,
      name = "acceptCurationProposal"),
  @JsonSubTypes.Type(
      value = RejectCurationProposalOperation.class,
      name = "rejectCurationProposal"),
})
@TemplateDiscriminatorProperty(
    label = "Operation",
    group = "operation",
    name = "operationDiscriminator",
    defaultValue = "search")
public sealed interface AwsContextOperation
    permits SearchOperation,
        TraverseOperation,
        AskOperation,
        ExecuteSqlOperation,
        CreateChangeSetOperation,
        ListCurationProposalsOperation,
        GetCurationProposalOperation,
        AcceptCurationProposalOperation,
        RejectCurationProposalOperation {}
