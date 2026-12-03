/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.testsupport;

import org.jspecify.annotations.Nullable;

/** Passes {@code null} where a test gives invalid input on purpose. */
public final class TestNulls {

  private TestNulls() {}

  /**
   * Returns the value unchanged. NullAway treats the result as non-null, so a test can pass {@code
   * null} to a non-null parameter to check how the code rejects it.
   *
   * @param value the value to pass, usually {@code null}
   * @param <T> the type of the value
   * @return the value
   */
  @SuppressWarnings("NullAway")
  public static <T> T castToNonNull(@Nullable T value) {
    return value;
  }
}
