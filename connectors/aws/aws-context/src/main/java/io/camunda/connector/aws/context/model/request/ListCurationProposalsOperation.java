/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@TemplateSubType(
    id = "listCurationProposals",
    label = "List curation proposals",
    description =
        "List the curation proposals of an AWS Context agent context, for example those waiting for review",
    keywords = {"curation proposals", "review queue", "pending changes", "approvals"})
public record ListCurationProposalsOperation(
    @TemplateProperty(
            id = "listCurationProposals.status",
            group = "listCurationProposals",
            label = "Status",
            tooltip = "Only list proposals with this status.",
            type = TemplateProperty.PropertyType.Dropdown,
            defaultValue = "PENDING_REVIEW",
            choices = {
              @DropdownPropertyChoice(value = "PENDING_REVIEW", label = "Pending review"),
              @DropdownPropertyChoice(value = "APPROVED", label = "Approved"),
              @DropdownPropertyChoice(value = "REJECTED", label = "Rejected"),
              @DropdownPropertyChoice(value = "PUBLISHING", label = "Publishing"),
              @DropdownPropertyChoice(value = "FAILED", label = "Failed"),
              @DropdownPropertyChoice(value = "SUPERSEDED", label = "Superseded"),
              @DropdownPropertyChoice(value = "ARCHIVED", label = "Archived")
            })
        ProposalStatus status,
    @Min(1)
        @Max(100)
        @TemplateProperty(
            id = "listCurationProposals.maxResults",
            group = "listCurationProposals",
            label = "Max results",
            tooltip = "Maximum number of proposals to return, from 1 to 100.",
            optional = true)
        Integer maxResults,
    @TemplateProperty(
            id = "listCurationProposals.nextToken",
            group = "listCurationProposals",
            label = "Pagination token",
            tooltip = "The nextToken from a previous response, to get the next page.",
            optional = true)
        String nextToken)
    implements AwsContextOperation {

  public enum ProposalStatus {
    PENDING_REVIEW,
    APPROVED,
    REJECTED,
    PUBLISHING,
    FAILED,
    SUPERSEDED,
    ARCHIVED
  }
}
