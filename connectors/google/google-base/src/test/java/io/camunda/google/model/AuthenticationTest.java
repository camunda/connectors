/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.google.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AuthenticationTest {

  @Test
  void toString_redactsEverySecret() {
    var auth =
        new Authentication(
            AuthenticationType.SERVICE_ACCOUNT,
            "SECRET-BEARER",
            "SECRET-CLIENT-ID",
            "SECRET-CLIENT-SECRET",
            "SECRET-REFRESH",
            "SECRET-KEY");

    assertThat(auth.toString()).doesNotContain("SECRET").contains("serviceAccountKey=[REDACTED]");
  }
}
