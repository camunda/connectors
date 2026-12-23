/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.docslint;

import java.util.List;
import java.util.Optional;

/** The findings of a check, in the order they were found. A violation fails the check. */
public record Findings(List<Finding> all) {

  public Findings {
    all = List.copyOf(all);
  }

  /** The violations, each after a line break, to fail the check. Empty without a violation. */
  public Optional<String> failureMessage() {
    final List<String> violations = all.stream().map(Finding::toString).toList();
    return violations.isEmpty()
        ? Optional.empty()
        : Optional.of("\n" + String.join("\n", violations));
  }
}
