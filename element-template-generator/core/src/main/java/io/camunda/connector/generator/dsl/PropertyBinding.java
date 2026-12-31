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

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Set;

public sealed interface PropertyBinding {

  @JsonProperty("type")
  String type();

  record ZeebeInput(String name) implements PropertyBinding {

    public ZeebeInput(String name) {
      this.name = sanitizeName(name);
    }

    private static String sanitizeName(String name) {
      // Replace invalid characters (e.g., dashes) with underscores
      String sanitized = name.replaceAll("[^a-zA-Z0-9_.]", "_");

      // Ensure it starts with a letter or underscore
      if (!sanitized.matches("[a-zA-Z_].*")) {
        sanitized = "_" + sanitized;
      }

      return sanitized;
    }

    @Override
    public String type() {
      return "zeebe:input";
    }
  }

  record ZeebeTaskHeader(String key) implements PropertyBinding {

    @Override
    public String type() {
      return "zeebe:taskHeader";
    }
  }

  record ZeebeUserTask() implements PropertyBinding {

    @Override
    public String type() {
      return "zeebe:userTask";
    }
  }

  record ZeebeTaskListener(String eventType) implements PropertyBinding {

    public ZeebeTaskListener {
      if (eventType == null
          || !Set.of("creating", "assigning", "updating", "completing", "canceling")
              .contains(eventType)) {
        throw new IllegalArgumentException("Unsupported task listener eventType: " + eventType);
      }
    }

    @Override
    public String type() {
      return "zeebe:taskListener";
    }
  }

  record ZeebeTaskDefinition(String property) implements PropertyBinding {

    public static ZeebeTaskDefinition TYPE = new ZeebeTaskDefinition("type");
    public static ZeebeTaskDefinition RETRIES = new ZeebeTaskDefinition("retries");

    @Override
    public String type() {
      return "zeebe:taskDefinition";
    }
  }

  record ZeebeProperty(String name) implements PropertyBinding {

    public static ZeebeProperty TYPE = new ZeebeProperty("inbound.type");

    @Override
    public String type() {
      return "zeebe:property";
    }
  }

  record ZeebeSubscriptionProperty(String name) implements PropertyBinding {
    public static ZeebeSubscriptionProperty CORRELATION_KEY =
        new ZeebeSubscriptionProperty("correlationKey");

    @Override
    public String type() {
      return "bpmn:Message#zeebe:subscription#property";
    }
  }

  record MessageProperty(String name) implements PropertyBinding {
    public static MessageProperty NAME = new MessageProperty("name");

    @Override
    public String type() {
      return "bpmn:Message#property";
    }
  }

  record ZeebeLinkedResource(String linkName, String property) implements PropertyBinding {

    @Override
    public String type() {
      return "zeebe:linkedResource";
    }
  }

  /**
   * Binding type used exclusively inside configuration templates. Maps a property to a key in the
   * configuration's value object. Never used for host element-template properties.
   */
  record ConfigurationTemplateProperty(String name) implements PropertyBinding {

    @Override
    public String type() {
      return "property";
    }
  }
}
