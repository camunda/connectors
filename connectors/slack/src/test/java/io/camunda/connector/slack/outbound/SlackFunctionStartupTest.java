/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.slack.outbound;

import static org.assertj.core.api.Assertions.assertThatCode;
import static uk.org.webcompere.systemstubs.SystemStubs.withEnvironmentVariables;

import org.junit.jupiter.api.Test;

class SlackFunctionStartupTest {

  @Test
  void startsWithAnInvalidProxyPort() throws Exception {
    // the runtime creates every connector function at start-up
    withEnvironmentVariables(
            "CONNECTOR_HTTPS_PROXY_HOST", "proxy.example.com",
            "CONNECTOR_HTTPS_PROXY_PORT", "99999")
        .execute(() -> assertThatCode(SlackFunction::new).doesNotThrowAnyException());
  }
}
