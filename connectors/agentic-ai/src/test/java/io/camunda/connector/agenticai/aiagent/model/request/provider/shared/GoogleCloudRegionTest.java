/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request.provider.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GoogleCloudRegionTest {

  // The Modeler tests the template pattern with RegExp.test, which searches like Matcher.find.
  private static final Pattern TEMPLATE_PATTERN =
      Pattern.compile(GoogleCloudRegion.TEMPLATE_PATTERN);

  @ParameterizedTest
  @ValueSource(
      strings = {
        "us-central1",
        "=region",
        "=if useEu then\n  \"europe-west4\"\nelse\n  \"us-central1\"",
        "secrets.REGION",
        "{{secrets.REGION}}",
        "{{ secrets.REGION }}"
      })
  void templatePatternAcceptsRegionFeelExpressionOrSecret(String value) {
    assertThat(TEMPLATE_PATTERN.matcher(value).find()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "camunda.secrets.REGION",
        "=camunda.secrets.REGION",
        "=if useEu then camunda.secrets.EU else \"us-central1\"",
        "10.0.0.5:8443/x#",
        "x@10.0.0.5",
        "a.b",
        "us-central1\nx"
      })
  void templatePatternRejectsOtherValues(String value) {
    assertThat(TEMPLATE_PATTERN.matcher(value).find()).isFalse();
  }
}
