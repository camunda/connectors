/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty.model;

/** The PagerDuty service region of an account, which decides the REST API host. */
public enum PagerDutyRegion {
  US("https://api.pagerduty.com"),
  EU("https://api.eu.pagerduty.com");

  private final String baseUrl;

  PagerDutyRegion(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  public String baseUrl() {
    return baseUrl;
  }
}
