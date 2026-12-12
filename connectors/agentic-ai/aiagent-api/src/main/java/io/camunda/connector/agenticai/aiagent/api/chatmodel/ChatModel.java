/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.api.chatmodel;

import io.camunda.connector.agenticai.aiagent.model.document.DocumentContentCapabilities;

/**
 * Per-provider chat model. One instance serves a single agent request across all of its
 * continuation rounds and must be closed once that request is done; a single {@link
 * #execute(ChatRequest)} invocation performs exactly one round-trip against the provider.
 */
public interface ChatModel extends AutoCloseable {

  ChatResult execute(ChatRequest request);

  /**
   * The document content types this model reads and the maximum document size in bytes per content
   * kind. The AI Agent checks a document's reference metadata against these capabilities before
   * adding its content to a model request.
   *
   * <p>The default covers text, PDF, and images ({@link DocumentContentCapabilities#defaults()}).
   * Providers that read other content types or enforce different limits override this method and
   * drive their content converter from the same declaration.
   */
  default DocumentContentCapabilities documentContentCapabilities() {
    return DocumentContentCapabilities.defaults();
  }

  @Override
  void close();
}
