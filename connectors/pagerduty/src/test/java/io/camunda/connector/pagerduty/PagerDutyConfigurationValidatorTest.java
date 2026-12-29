/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.camunda.connector.api.validation.ConfigurationValidationResult;
import io.camunda.connector.api.validation.ConfigurationValidationResult.ErrorCode;
import io.camunda.connector.api.validation.ConfigurationValidator;
import io.camunda.connector.http.client.client.apache.CustomApacheHttpClient;
import io.camunda.connector.pagerduty.model.PagerDutyCredentialConfiguration;
import io.camunda.connector.pagerduty.model.PagerDutyRegion;
import java.util.ServiceLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@WireMockTest
class PagerDutyConfigurationValidatorTest {

  private PagerDutyConfigurationValidator validator;

  @BeforeEach
  void setUp(WireMockRuntimeInfo wm) {
    validator =
        new PagerDutyConfigurationValidator(
            new CustomApacheHttpClient(), region -> wm.getHttpBaseUrl() + "/" + region);
  }

  @Test
  void succeedsWhenPagerDutyAcceptsTheKeyInTheRegion() {
    stubFor(get("/EU/abilities").willReturn(okJson("{\"abilities\": []}")));

    var result =
        validator.validate(new PagerDutyCredentialConfiguration("key", PagerDutyRegion.EU));

    assertThat(result).isEqualTo(ConfigurationValidationResult.success());
    verify(
        getRequestedFor(urlEqualTo("/EU/abilities"))
            .withHeader("Authorization", equalTo("Token token=key")));
  }

  @Test
  void failsAsUnauthorizedWhenPagerDutyRejectsTheKey() {
    stubFor(get("/US/abilities").willReturn(aResponse().withStatus(401)));

    var result = validator.validate(new PagerDutyCredentialConfiguration("key", null));

    assertThat(result.code()).isEqualTo(ErrorCode.UNAUTHORIZED.name());
  }

  @Test
  void failsWithoutARequestWhenTheKeyIsMissing() {
    var result =
        validator.validate(
            new PagerDutyCredentialConfiguration("Token token=", PagerDutyRegion.US));

    assertThat(result.code()).isEqualTo(ErrorCode.INVALID_INPUT.name());
  }

  @Test
  void failsGenericallyOnOtherErrors() {
    stubFor(get("/US/abilities").willReturn(aResponse().withStatus(500)));

    var result =
        validator.validate(new PagerDutyCredentialConfiguration("key", PagerDutyRegion.US));

    assertThat(result.code()).isEqualTo(ErrorCode.ERROR.name());
  }

  @Test
  void isRegisteredForServiceLoading() {
    assertThat(ServiceLoader.load(ConfigurationValidator.class).stream())
        .anyMatch(p -> p.type() == PagerDutyConfigurationValidator.class);
  }
}
