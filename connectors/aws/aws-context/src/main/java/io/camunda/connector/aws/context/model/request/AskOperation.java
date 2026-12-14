/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@TemplateSubType(
    id = "ask",
    label = "Ask",
    description =
        "Ask AWS Context a question and get an answer with citations from the agent context",
    keywords = {"ask question", "agentic retrieval", "agentic search", "answer question"})
public record AskOperation(
    @NotBlank
        @TemplateProperty(
            id = "ask.question",
            group = "ask",
            label = "Question",
            tooltip = "The question to answer from the agent context.",
            placeholder = "What is the average risk of default across our loans?")
        String question,
    @Size(max = 1024)
        @Pattern(regexp = "^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
        @TemplateProperty(
            id = "ask.sessionId",
            group = "ask",
            label = "Session ID",
            tooltip =
                "Groups related questions into one session in AWS Context. Letters, digits, hyphens and underscores only.",
            optional = true)
        String sessionId,
    @Min(1)
        @TemplateProperty(
            id = "ask.maxIterations",
            group = "ask",
            label = "Max iterations",
            tooltip =
                "Maximum number of retrieval steps the AWS Context agent may take before it answers.",
            optional = true)
        Integer maxIterations)
    implements AwsContextOperation {}
