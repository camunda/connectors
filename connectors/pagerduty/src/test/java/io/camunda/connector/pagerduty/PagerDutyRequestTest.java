/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.pagerduty.model.PagerDutyRegion;
import io.camunda.connector.pagerduty.model.PagerDutyRequest;
import io.camunda.connector.runtime.test.outbound.OutboundConnectorContextBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PagerDutyRequestTest {

  private static PagerDutyRequest bind(String authentication) {
    return OutboundConnectorContextBuilder.create()
        .variables("{" + authentication + "\"operation\": {\"type\": \"listOnCalls\"}}")
        .build()
        .bindVariables(PagerDutyRequest.class);
  }

  @Test
  void dropsTheInlineAuthenticationWhenACredentialIsBound() {
    var request =
        bind(
            "\"pagerDutyCredential\": {\"apiKey\": \"credential-key\"},"
                + " \"pagerDutyAuthentication\": {\"apiKey\": \"inline-key\", \"region\": \"EU\"},");

    assertThat(request.pagerDutyAuthentication()).isNull();
    assertThat(request.apiKey()).isEqualTo("credential-key");
    assertThat(request.region()).isEqualTo(PagerDutyRegion.US);
  }

  @Test
  void ignoresANonObjectInlineAuthenticationWhenACredentialIsBound() {
    var request =
        bind(
            "\"pagerDutyCredential\": {\"apiKey\": \"credential-key\"},"
                + " \"pagerDutyAuthentication\": \"not an object\",");

    assertThat(request.apiKey()).isEqualTo("credential-key");
  }

  @Test
  void ignoresAnInlineAuthenticationThatDoesNotBindWhenACredentialIsBound() {
    var request =
        bind(
            "\"pagerDutyCredential\": {\"apiKey\": \"credential-key\"},"
                + " \"pagerDutyAuthentication\": {\"region\": \"APAC\"},");

    assertThat(request.apiKey()).isEqualTo("credential-key");
  }

  @Test
  void usesTheInlineRegion() {
    var request =
        bind("\"pagerDutyAuthentication\": {\"apiKey\": \"inline-key\", \"region\": \"EU\"},");

    assertThat(request.region()).isEqualTo(PagerDutyRegion.EU);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {"key|key", "' key '|key", "Token token=key|key", "token TOKEN= key|key"})
  void normalisesTheApiKey(String entered, String expected) {
    assertThat(PagerDutyRequest.normaliseApiKey(entered)).isEqualTo(expected);
  }

  @Test
  void redactsTheKeys() {
    var request =
        bind(
            "\"pagerDutyCredential\": {\"apiKey\": \"credential-key\"},"
                + " \"pagerDutyAuthentication\": {\"apiKey\": \"inline-key\"},");
    var inline = bind("\"pagerDutyAuthentication\": {\"apiKey\": \"inline-key\"},");

    assertThat(request.toString()).doesNotContain("credential-key");
    assertThat(inline.toString()).doesNotContain("inline-key");
  }
}
