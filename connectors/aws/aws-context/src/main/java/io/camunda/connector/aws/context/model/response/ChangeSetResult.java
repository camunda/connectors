/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

/** Status is PUBLISHED when applied at once, or PENDING when a curation policy holds it. */
public record ChangeSetResult(String id, String status, String accessControl) {}
