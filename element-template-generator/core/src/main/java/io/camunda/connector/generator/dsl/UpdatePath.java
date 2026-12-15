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
package io.camunda.connector.generator.dsl;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One entry of a template's {@code updatePaths}: either an update within this template ({@code
 * beforeVersion}) or a migration from another template ({@code templateId}).
 *
 * <p>Modelers show {@code changes} (Markdown) when users review an update, and apply {@code hints}
 * to move user input to new bindings.
 *
 * @see <a
 *     href="https://github.com/camunda/element-templates-json-schema/pull/270">element-templates-json-schema#270</a>
 */
@JsonInclude(Include.NON_NULL)
@JsonPropertyOrder({"beforeVersion", "templateId", "message", "changes", "hints"})
public record UpdatePath(
    Long beforeVersion,
    String templateId,
    String message,
    String changes,
    @JsonInclude(Include.NON_EMPTY) List<Hint> hints) {

  public UpdatePath {
    templateId = templateId == null || templateId.isBlank() ? null : templateId;
    List<String> errors = new ArrayList<>();
    if ((beforeVersion == null) == (templateId == null)) {
      errors.add("exactly one of beforeVersion or templateId is required");
    }
    if (beforeVersion != null && beforeVersion < 1) {
      errors.add("beforeVersion must be positive");
    }
    if (message != null && beforeVersion != null) {
      errors.add("message is only allowed on a migration (templateId)");
    }
    if (!errors.isEmpty()) {
      throw new IllegalArgumentException("Invalid update path: " + String.join(", ", errors));
    }
    hints = hints == null ? List.of() : List.copyOf(hints);
  }

  /** An update within this template, for elements on a version below {@code beforeVersion}. */
  public static UpdatePath update(long beforeVersion, String changes, List<Hint> hints) {
    return new UpdatePath(beforeVersion, null, null, changes, hints);
  }

  /** A migration from the template with the given ID. */
  public static UpdatePath migration(
      String templateId, String message, String changes, List<Hint> hints) {
    return new UpdatePath(null, templateId, message, changes, hints);
  }

  /**
   * Moves the value of the {@code from} binding to the {@code to} binding. {@code values} maps
   * source values to target values; {@code *} maps any other value.
   */
  @JsonInclude(Include.NON_EMPTY)
  public record Hint(PropertyBinding from, PropertyBinding to, Map<String, Object> values) {

    public Hint {
      if (from == null || to == null) {
        throw new IllegalArgumentException("Update path hint requires from and to bindings");
      }
      values = values == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
  }
}
