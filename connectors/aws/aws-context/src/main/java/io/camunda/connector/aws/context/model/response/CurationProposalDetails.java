/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

import java.util.List;
import java.util.Map;

/**
 * A curation proposal with the changes it holds.
 *
 * @param triggeringPolicyIds the policies that held the change set for review
 * @param changes one page of the change set's operations, or null when the change set is
 *     ACL_RESTRICTED and the caller may not read it
 * @param changesNextToken pass back as changesNextToken to get the next page of changes
 */
public record CurationProposalDetails(
    CurationProposal proposal,
    List<String> triggeringPolicyIds,
    List<ProposedChange> changes,
    String changesNextToken) {

  /**
   * One change in the proposal. For a put of a node, nodeId is a placeholder such as ~operations/0,
   * not the node's ID in the agent context.
   */
  public record ProposedChange(
      String action, String nodeId, Edge edge, Map<String, Object> properties) {}
}
