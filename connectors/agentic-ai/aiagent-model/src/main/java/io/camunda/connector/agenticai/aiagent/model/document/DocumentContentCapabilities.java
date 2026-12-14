/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.document;

import java.nio.charset.Charset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Declares which document content types a chat model reads and the maximum document size in bytes
 * for each {@link DocumentContentKind}.
 *
 * <p>Each provider builds one instance that serves both as its SPI capability declaration and as
 * the content-type classifier for its request converter, keeping the two in sync.
 *
 * <p>Matching runs in declaration order against the normalized MIME essence ({@code type/subtype},
 * lowercased, with parameters stripped).
 */
public final class DocumentContentCapabilities {

  private static final Pattern MIME_TOKEN = Pattern.compile("[!#$%&'*+\\-.^_`|~0-9a-z]+");

  /** Default maximum size in bytes for {@link DocumentContentKind#TEXT} documents (5 MiB). */
  public static final long DEFAULT_TEXT_MAX_SIZE_BYTES = 5L * 1024 * 1024;

  /** Default maximum size in bytes for {@link DocumentContentKind#PDF} documents (10 MiB). */
  public static final long DEFAULT_PDF_MAX_SIZE_BYTES = 10L * 1024 * 1024;

  /** Default maximum size in bytes for {@link DocumentContentKind#IMAGE} documents (5 MiB). */
  public static final long DEFAULT_IMAGE_MAX_SIZE_BYTES = 5L * 1024 * 1024;

  /** Standard raster image media types supported by chat model providers. */
  public static final List<MediaTypePattern> STANDARD_IMAGE_MEDIA_TYPES =
      List.of(
          MediaTypePattern.exact("image/jpeg"),
          MediaTypePattern.exact("image/png"),
          MediaTypePattern.exact("image/gif"),
          MediaTypePattern.exact("image/webp"));

  /** Standard PDF media type supported by chat model providers. */
  public static final List<MediaTypePattern> STANDARD_PDF_MEDIA_TYPES =
      List.of(MediaTypePattern.exact("application/pdf"));

  /**
   * Standard text and structured-text media types supported by chat model providers: {@code
   * text/*}, JSON/XML/YAML, and the structured syntax suffixes {@code +json}, {@code +xml}, and
   * {@code +yaml}.
   */
  public static final List<MediaTypePattern> STANDARD_TEXT_MEDIA_TYPES =
      List.of(
          MediaTypePattern.typeWildcard("text"),
          MediaTypePattern.exact("application/json"),
          MediaTypePattern.exact("application/xml"),
          MediaTypePattern.exact("application/yaml"),
          MediaTypePattern.exact("application/x-yaml"),
          MediaTypePattern.structuredSuffix("json"),
          MediaTypePattern.structuredSuffix("xml"),
          MediaTypePattern.structuredSuffix("yaml"));

  private static final DocumentContentCapabilities DEFAULTS =
      builder()
          .allow(
              DocumentContentKind.IMAGE, DEFAULT_IMAGE_MAX_SIZE_BYTES, STANDARD_IMAGE_MEDIA_TYPES)
          .allow(DocumentContentKind.PDF, DEFAULT_PDF_MAX_SIZE_BYTES, STANDARD_PDF_MEDIA_TYPES)
          .allow(DocumentContentKind.TEXT, DEFAULT_TEXT_MAX_SIZE_BYTES, STANDARD_TEXT_MEDIA_TYPES)
          .build();

  private final Map<DocumentContentKind, KindCapability> byKind;

  private DocumentContentCapabilities(Map<DocumentContentKind, KindCapability> byKind) {
    this.byKind = Collections.unmodifiableMap(new LinkedHashMap<>(byKind));
  }

  /**
   * Default document content capabilities covering standard images, PDF, and text documents. Custom
   * providers that do not override capability reporting inherit these defaults and may widen them
   * via {@link #toBuilder()}.
   */
  public static DocumentContentCapabilities defaults() {
    return DEFAULTS;
  }

  /** Returns a new empty builder. */
  public static Builder builder() {
    return new Builder();
  }

  /** Returns a builder pre-populated with all kind capabilities of this instance. */
  public Builder toBuilder() {
    final var builder = new Builder();
    byKind.values().forEach(builder::allow);
    return builder;
  }

  /**
   * Normalizes a raw HTTP {@code Content-Type} header value to its lowercase {@code type/subtype}
   * essence, stripping parameters.
   *
   * @param rawContentType raw content-type value, possibly containing parameters such as {@code ;
   *     charset=UTF-8}
   * @return normalized {@code type/subtype}, or {@code null} if absent, blank, malformed, or
   *     specifying an unsupported {@code charset} parameter
   */
  public static @Nullable String normalizeMimeType(@Nullable String rawContentType) {
    if (rawContentType == null || rawContentType.isBlank()) {
      return null;
    }
    final var parts = rawContentType.split(";", -1);
    final var essence = parts[0].trim().toLowerCase(Locale.ROOT);
    if (!isValidMimeEssence(essence)) {
      return null;
    }
    for (int i = 1; i < parts.length; i++) {
      final var param = parts[i].trim();
      if (param.isEmpty()) {
        return null;
      }
      final int eq = param.indexOf('=');
      if (eq <= 0 || eq == param.length() - 1) {
        return null;
      }
      final var name = param.substring(0, eq).trim().toLowerCase(Locale.ROOT);
      if (!MIME_TOKEN.matcher(name).matches()) {
        return null;
      }
      var value = param.substring(eq + 1).trim();
      if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
        value = value.substring(1, value.length() - 1).trim();
      }
      if (value.isEmpty()) {
        return null;
      }
      if ("charset".equals(name)) {
        try {
          if (!Charset.isSupported(value)) {
            return null;
          }
        } catch (IllegalArgumentException e) {
          return null;
        }
      }
    }
    return essence;
  }

  private static boolean isValidMimeEssence(String essence) {
    final int slash = essence.indexOf('/');
    if (slash <= 0 || slash == essence.length() - 1 || essence.indexOf('/', slash + 1) >= 0) {
      return false;
    }
    final var type = essence.substring(0, slash);
    final var subtype = essence.substring(slash + 1);
    return MIME_TOKEN.matcher(type).matches() && MIME_TOKEN.matcher(subtype).matches();
  }

  /**
   * Matches {@code rawContentType} against the declared capabilities in declaration order.
   *
   * @return the first matching {@link KindCapability}, or empty if {@code rawContentType} is
   *     absent, unparseable, or unsupported
   */
  public Optional<KindCapability> match(@Nullable String rawContentType) {
    final var normalized = normalizeMimeType(rawContentType);
    if (normalized == null) {
      return Optional.empty();
    }
    for (final var capability : byKind.values()) {
      if (capability.matches(normalized)) {
        return Optional.of(capability);
      }
    }
    return Optional.empty();
  }

  /**
   * Classifies {@code rawContentType} to its declared {@link DocumentContentKind}.
   *
   * @return the matching kind, or empty if {@code rawContentType} is absent, unparseable, or
   *     unsupported
   */
  public Optional<DocumentContentKind> classify(@Nullable String rawContentType) {
    return match(rawContentType).map(KindCapability::kind);
  }

  /** All declared kind capabilities, in declaration order. */
  public List<KindCapability> capabilities() {
    return List.copyOf(byKind.values());
  }

  /** The capability declared for {@code kind}, if any. */
  public Optional<KindCapability> capability(DocumentContentKind kind) {
    return Optional.ofNullable(byKind.get(Objects.requireNonNull(kind, "kind must not be null")));
  }

  /**
   * Representative concrete MIME types covering every declared {@link MediaTypePattern}, in
   * declaration order without duplicates.
   */
  public List<String> sampleMimeTypes() {
    final var samples = new LinkedHashSet<String>();
    for (final var capability : byKind.values()) {
      for (final var pattern : capability.mediaTypes()) {
        samples.addAll(pattern.sampleMimeTypes());
      }
    }
    return List.copyOf(samples);
  }

  /**
   * Applies operator-configured per-kind maximum size limits on top of these provider capabilities.
   *
   * <p>An operator limit can only lower a provider limit ({@code Math.min(providerLimit,
   * operatorLimit)}). Operator limits for kinds not declared by this provider have no effect.
   *
   * @param operatorMaxSizeBytes positive byte limits keyed by content kind
   * @return effective capabilities with the tighter limits applied
   * @throws IllegalArgumentException if any configured operator limit is not positive
   */
  public DocumentContentCapabilities withOperatorLimits(
      Map<DocumentContentKind, Long> operatorMaxSizeBytes) {
    Objects.requireNonNull(operatorMaxSizeBytes, "operatorMaxSizeBytes must not be null");
    for (final var entry : operatorMaxSizeBytes.entrySet()) {
      final var kind = Objects.requireNonNull(entry.getKey(), "kind must not be null");
      final long limit = Objects.requireNonNull(entry.getValue(), "limit must not be null");
      if (limit <= 0) {
        throw new IllegalArgumentException(
            "Operator size limit for kind '%s' must be positive, got: %d".formatted(kind, limit));
      }
    }
    if (operatorMaxSizeBytes.isEmpty()) {
      return this;
    }
    final var updated = new LinkedHashMap<DocumentContentKind, KindCapability>(byKind.size());
    for (final var entry : byKind.entrySet()) {
      final var capability = entry.getValue();
      final var operatorLimit = operatorMaxSizeBytes.get(entry.getKey());
      if (operatorLimit != null && operatorLimit < capability.maxSizeBytes()) {
        updated.put(
            entry.getKey(),
            new KindCapability(capability.kind(), capability.mediaTypes(), operatorLimit));
      } else {
        updated.put(entry.getKey(), capability);
      }
    }
    return new DocumentContentCapabilities(updated);
  }

  @Override
  public boolean equals(@Nullable Object other) {
    return this == other
        || (other instanceof DocumentContentCapabilities that && byKind.equals(that.byKind));
  }

  @Override
  public int hashCode() {
    return byKind.hashCode();
  }

  @Override
  public String toString() {
    return "DocumentContentCapabilities" + byKind.values();
  }

  /**
   * Media-type patterns and maximum document size in bytes for one {@link DocumentContentKind}.
   *
   * @param kind the content kind
   * @param mediaTypes non-empty list of patterns matched against normalized {@code type/subtype}
   * @param maxSizeBytes positive maximum size in bytes accepted for this kind
   */
  public record KindCapability(
      DocumentContentKind kind, List<MediaTypePattern> mediaTypes, long maxSizeBytes) {

    public KindCapability {
      Objects.requireNonNull(kind, "kind must not be null");
      Objects.requireNonNull(mediaTypes, "mediaTypes must not be null");
      if (mediaTypes.isEmpty()) {
        throw new IllegalArgumentException(
            "mediaTypes must not be empty for kind '%s'".formatted(kind));
      }
      mediaTypes = List.copyOf(mediaTypes);
      if (maxSizeBytes <= 0) {
        throw new IllegalArgumentException(
            "maxSizeBytes must be positive for kind '%s', got: %d".formatted(kind, maxSizeBytes));
      }
    }

    /** Whether any declared pattern matches {@code normalizedMimeType}. */
    public boolean matches(String normalizedMimeType) {
      for (final var pattern : mediaTypes) {
        if (pattern.matches(normalizedMimeType)) {
          return true;
        }
      }
      return false;
    }
  }

  /**
   * Pattern matching normalized MIME types ({@code type/subtype} in lowercase, without parameters).
   */
  public sealed interface MediaTypePattern
      permits MediaTypePattern.Exact,
          MediaTypePattern.TypeWildcard,
          MediaTypePattern.StructuredSuffix {

    /** Whether this pattern matches a normalized {@code type/subtype} string. */
    boolean matches(String normalizedMimeType);

    /** Representative concrete MIME types that satisfy this pattern. */
    List<String> sampleMimeTypes();

    /** Matches an exact MIME type (for example {@code application/pdf}). */
    static Exact exact(String mimeType) {
      return new Exact(mimeType);
    }

    /** Matches every subtype under a top-level MIME type (for example {@code text/*}). */
    static TypeWildcard typeWildcard(String type) {
      return new TypeWildcard(type);
    }

    /** Matches any MIME type ending with {@code +<suffix>} (for example {@code +json}). */
    static StructuredSuffix structuredSuffix(String suffix) {
      return new StructuredSuffix(suffix);
    }

    /** Exact MIME type match ({@code type/subtype}). */
    record Exact(String mimeType) implements MediaTypePattern {
      public Exact {
        Objects.requireNonNull(mimeType, "mimeType must not be null");
        mimeType = mimeType.trim().toLowerCase(Locale.ROOT);
        if (!isValidMimeEssence(mimeType)) {
          throw new IllegalArgumentException(
              "Exact media type must be a valid type/subtype, got: '%s'".formatted(mimeType));
        }
      }

      @Override
      public boolean matches(String normalizedMimeType) {
        return mimeType.equals(normalizedMimeType);
      }

      @Override
      public List<String> sampleMimeTypes() {
        return List.of(mimeType);
      }
    }

    /** Top-level MIME type wildcard match ({@code <type>/*}). */
    record TypeWildcard(String type) implements MediaTypePattern {
      public TypeWildcard {
        Objects.requireNonNull(type, "type must not be null");
        type = type.trim().toLowerCase(Locale.ROOT);
        if (!MIME_TOKEN.matcher(type).matches()) {
          throw new IllegalArgumentException(
              "Wildcard media type prefix must be a valid MIME token, got: '%s'".formatted(type));
        }
      }

      @Override
      public boolean matches(String normalizedMimeType) {
        return normalizedMimeType.startsWith(type + "/");
      }

      @Override
      public List<String> sampleMimeTypes() {
        return "text".equals(type)
            ? List.of("text/plain", "text/csv", "text/x-custom")
            : List.of(type + "/x-sample");
      }
    }

    /** RFC 6839-style structured syntax suffix match (for example {@code +json}). */
    record StructuredSuffix(String suffix) implements MediaTypePattern {
      public StructuredSuffix {
        Objects.requireNonNull(suffix, "suffix must not be null");
        suffix = suffix.trim().toLowerCase(Locale.ROOT);
        if (!MIME_TOKEN.matcher(suffix).matches()) {
          throw new IllegalArgumentException(
              "Structured suffix must be a valid MIME token, got: '%s'".formatted(suffix));
        }
      }

      @Override
      public boolean matches(String normalizedMimeType) {
        final int slash = normalizedMimeType.indexOf('/');
        final var token = "+" + suffix;
        return slash > 0
            && normalizedMimeType.endsWith(token)
            && normalizedMimeType.length() > slash + 1 + token.length();
      }

      @Override
      public List<String> sampleMimeTypes() {
        return List.of("application/vnd.camunda.test+" + suffix);
      }
    }
  }

  /** Mutable builder for {@link DocumentContentCapabilities}. */
  public static final class Builder {

    private final Map<DocumentContentKind, KindCapability> byKind = new LinkedHashMap<>();

    private Builder() {}

    /** Adds or replaces the capability for {@code capability.kind()}. */
    public Builder allow(KindCapability capability) {
      Objects.requireNonNull(capability, "capability must not be null");
      byKind.put(capability.kind(), capability);
      return this;
    }

    /** Adds or replaces the capability for {@code kind}. */
    public Builder allow(
        DocumentContentKind kind, long maxSizeBytes, List<? extends MediaTypePattern> mediaTypes) {
      Objects.requireNonNull(mediaTypes, "mediaTypes must not be null");
      return allow(new KindCapability(kind, List.copyOf(mediaTypes), maxSizeBytes));
    }

    /** Adds or replaces the capability for {@code kind}. */
    public Builder allow(
        DocumentContentKind kind, long maxSizeBytes, MediaTypePattern... mediaTypes) {
      return allow(kind, maxSizeBytes, List.of(mediaTypes));
    }

    /** Removes the capability for {@code kind}, if present. */
    public Builder disallow(DocumentContentKind kind) {
      byKind.remove(Objects.requireNonNull(kind, "kind must not be null"));
      return this;
    }

    /** Builds an immutable {@link DocumentContentCapabilities} instance. */
    public DocumentContentCapabilities build() {
      return new DocumentContentCapabilities(byKind);
    }
  }
}
