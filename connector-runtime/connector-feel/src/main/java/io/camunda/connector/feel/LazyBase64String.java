/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.camunda.connector.feel;

import java.util.Base64;
import org.camunda.feel.syntaxtree.ValString;

/**
 * FEEL string holding the Base64 form of a binary value, encoded when it is first read.
 *
 * <p>The engine maps all values of a list or context up front, so encoding eagerly would hold the
 * Base64 string of every binary value in memory, even for an expression that only counts rows.
 *
 * <p>The engine reads a {@link ValString} only through {@link #value()}, including in {@code
 * equals} and {@code hashCode}, so this behaves like any other FEEL string.
 */
final class LazyBase64String extends ValString {

  private final byte[] bytes;
  private String encoded;

  LazyBase64String(final byte[] bytes) {
    super(null);
    this.bytes = bytes;
  }

  @Override
  public String value() {
    if (encoded == null) {
      encoded = Base64.getEncoder().encodeToString(bytes);
    }
    return encoded;
  }
}
