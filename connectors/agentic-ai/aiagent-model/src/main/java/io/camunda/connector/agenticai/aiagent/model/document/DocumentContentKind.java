/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Coarse kind of document content that a chat model provider reads (for example {@link #TEXT},
 * {@link #PDF}, {@link #IMAGE}, or provider-specific kinds such as {@link #OFFICE}, {@code audio},
 * or {@code video}).
 *
 * <p>Kinds are normalized lowercase kebab-case identifiers so providers can widen the set of
 * supported document kinds and operators can configure per-kind size limits using the same keys.
 *
 * @param value normalized non-blank lowercase identifier matching {@code [a-z][a-z0-9-]*}
 */
public record DocumentContentKind(String value) {

  private static final Pattern VALID_KIND = Pattern.compile("[a-z][a-z0-9-]*");

  /** Plain text and structured text formats (such as JSON, XML, and YAML). */
  public static final DocumentContentKind TEXT = new DocumentContentKind("text");

  /** PDF documents ({@code application/pdf}). */
  public static final DocumentContentKind PDF = new DocumentContentKind("pdf");

  /** Raster image documents (such as PNG, JPEG, GIF, and WebP). */
  public static final DocumentContentKind IMAGE = new DocumentContentKind("image");

  /** Office document formats (such as Word and Excel files). */
  public static final DocumentContentKind OFFICE = new DocumentContentKind("office");

  public DocumentContentKind {
    Objects.requireNonNull(value, "value must not be null");
    value = value.trim().toLowerCase(Locale.ROOT);
    if (!VALID_KIND.matcher(value).matches()) {
      throw new IllegalArgumentException(
          "Document content kind must match [a-z][a-z0-9-]*, got: '%s'".formatted(value));
    }
  }

  /**
   * Returns a normalized {@link DocumentContentKind} for the given name.
   *
   * @param value non-blank kind name (trimmed and lowercased)
   * @throws IllegalArgumentException if {@code value} does not match {@code [a-z][a-z0-9-]*} after
   *     trimming and lowercasing
   */
  public static DocumentContentKind of(String value) {
    return new DocumentContentKind(value);
  }

  @Override
  public String toString() {
    return value;
  }
}
