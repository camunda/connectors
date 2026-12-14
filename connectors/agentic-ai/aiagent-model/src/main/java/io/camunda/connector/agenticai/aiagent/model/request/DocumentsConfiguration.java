/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.aiagent.model.request;

import io.camunda.connector.agenticai.aiagent.model.document.DocumentDelivery;
import io.camunda.connector.generator.java.annotation.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * How the agent handles the documents of its conversation.
 *
 * @param references whether a new agent instance tracks its documents: the model gets a reference
 *     to each document and the tools to load and return them. The v2 element templates set it to
 *     {@code true} in a hidden property. A missing value is {@code false}.
 * @param userPromptDelivery how the model gets the documents of the user prompt. A missing value is
 *     {@link DocumentDelivery#CONTENT}.
 */
@UserPromptDeliveryAvailable
public record DocumentsConfiguration(
    @TemplateProperty(
            type = TemplateProperty.PropertyType.Hidden,
            feel = FeelMode.disabled,
            defaultValue = "=true")
        boolean references,
    @TemplateProperty(
            group = "userPrompt",
            label = "Document delivery",
            tooltip =
                "Reference (recommended): the model loads the content of a document when it needs it. "
                    + "Content: the model gets the full content of every document with the prompt, which uses more tokens. "
                    + "See the <a href=\"https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/agentic-ai-aiagent-documents/\">documentation</a>.",
            type = TemplateProperty.PropertyType.Dropdown,
            choices = {
              @TemplateProperty.DropdownPropertyChoice(value = "reference", label = "Reference"),
              @TemplateProperty.DropdownPropertyChoice(value = "content", label = "Content")
            },
            defaultValue = "reference")
        DocumentDelivery userPromptDelivery) {

  /** Document references off, as for an element without document configuration. */
  public static final DocumentsConfiguration REFERENCES_OFF =
      new DocumentsConfiguration(false, DocumentDelivery.CONTENT);

  public DocumentsConfiguration(boolean references, @Nullable DocumentDelivery userPromptDelivery) {
    this.references = references;
    // a custom template that turns document references off sets no delivery
    this.userPromptDelivery =
        Objects.requireNonNullElse(userPromptDelivery, DocumentDelivery.CONTENT);
  }
}
