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
import jakarta.validation.constraints.Size;

@TemplateSubType(
    id = "rejectCurationProposal",
    label = "Reject curation proposal",
    description = "Reject a held AWS Context curation proposal, so its change set is not applied",
    keywords = {"reject proposal", "decline change", "curator rejection"})
public record RejectCurationProposalOperation(
    @NotBlank
        @TemplateProperty(
            id = "rejectCurationProposal.curationProposalId",
            group = "rejectCurationProposal",
            label = "Curation proposal ID",
            tooltip = "ID of the proposal, from List curation proposals.")
        String curationProposalId,
    @NotBlank
        @TemplateProperty(
            id = "rejectCurationProposal.revisionId",
            group = "rejectCurationProposal",
            label = "Revision ID",
            tooltip =
                "Revision ID of the proposal the reviewer saw. AWS Context refuses the request if the proposal has changed since.")
        String revisionId,
    @Size(min = 1, max = 64)
        @TemplateProperty(
            id = "rejectCurationProposal.clientToken",
            group = "rejectCurationProposal",
            label = "Idempotency token",
            tooltip =
                "Optional. AWS Context ignores a repeated request with the same token for 8 hours.",
            optional = true)
        String clientToken)
    implements AwsContextOperation {}
