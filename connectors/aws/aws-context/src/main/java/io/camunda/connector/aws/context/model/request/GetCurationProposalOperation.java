/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.NotBlank;

@TemplateSubType(
    id = "getCurationProposal",
    label = "Get curation proposal",
    description =
        "Get an AWS Context curation proposal with the changes it holds, so a curator can review them",
    keywords = {"get proposal", "review change", "proposal details", "curator review"})
public record GetCurationProposalOperation(
    @NotBlank
        @TemplateProperty(
            id = "getCurationProposal.curationProposalId",
            group = "getCurationProposal",
            label = "Curation proposal ID",
            tooltip = "ID of the proposal, from List curation proposals.")
        String curationProposalId,
    @TemplateProperty(
            id = "getCurationProposal.changesNextToken",
            group = "getCurationProposal",
            label = "Changes pagination token",
            tooltip =
                "The changesNextToken from a previous response, to get the next page of up to 100 changes.",
            optional = true)
        String changesNextToken)
    implements AwsContextOperation {}
