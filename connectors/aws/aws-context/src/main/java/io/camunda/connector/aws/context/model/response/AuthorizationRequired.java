/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.response;

/** Returned when the caller must first grant consent to a third-party source. */
public record AuthorizationRequired(String authorizationUrl, String message) {}
