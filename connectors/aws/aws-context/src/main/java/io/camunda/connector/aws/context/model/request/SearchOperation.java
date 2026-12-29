/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.aws.context.model.request;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateSubType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@TemplateSubType(
    id = "search",
    label = "Search",
    description = "Find entities in an AWS Context agent context that match a query",
    keywords = {"search context", "find entities", "semantic search", "keyword search"})
public record SearchOperation(
    @NotBlank
        @Size(max = 35000)
        @TemplateProperty(
            id = "search.query",
            group = "search",
            label = "Query",
            tooltip = "Words or a natural-language question to search for.",
            placeholder = "loan default risk")
        String query,
    @TemplateProperty(
            id = "search.searchType",
            group = "search",
            label = "Search type",
            tooltip =
                "Keyword matches exact terms, semantic matches meaning, and auto lets AWS Context choose.",
            type = TemplateProperty.PropertyType.Dropdown,
            defaultValue = "AUTO",
            choices = {
              @DropdownPropertyChoice(value = "AUTO", label = "Auto"),
              @DropdownPropertyChoice(value = "SEMANTIC", label = "Semantic"),
              @DropdownPropertyChoice(value = "KEYWORD", label = "Keyword")
            })
        SearchType searchType,
    @Min(1)
        @Max(50)
        @TemplateProperty(
            id = "search.maxResults",
            group = "search",
            label = "Max results",
            tooltip = "Maximum number of entities to return, from 1 to 50.",
            optional = true)
        Integer maxResults,
    @TemplateProperty(
            id = "search.nextToken",
            group = "search",
            label = "Pagination token",
            tooltip = "The nextToken from a previous response, to get the next page.",
            optional = true)
        String nextToken)
    implements AwsContextOperation {

  public enum SearchType {
    AUTO,
    SEMANTIC,
    KEYWORD
  }
}
