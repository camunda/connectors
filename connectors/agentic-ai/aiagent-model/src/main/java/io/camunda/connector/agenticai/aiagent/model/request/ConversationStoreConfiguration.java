/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request;

/** Configuration of a conversation store, identified by the type of store which handles it. */
public interface ConversationStoreConfiguration {

  /**
   * The type identifier of the conversation store this configuration is meant for.
   *
   * @return the store type
   */
  String storeType();
}
