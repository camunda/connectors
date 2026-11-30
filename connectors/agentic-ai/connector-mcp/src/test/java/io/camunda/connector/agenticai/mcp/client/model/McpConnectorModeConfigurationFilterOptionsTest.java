/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.agenticai.mcp.client.model;

import static io.camunda.connector.agenticai.testsupport.TestNulls.castToNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.connector.agenticai.mcp.client.filters.AllowDenyList;
import io.camunda.connector.agenticai.mcp.client.filters.FilterOptions;
import io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration.StandaloneModeConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpConnectorModeConfiguration.ToolModeConfiguration;
import io.camunda.connector.agenticai.mcp.client.model.McpStandaloneOperationConfiguration.ListToolsOperationConfiguration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpConnectorModeConfigurationFilterOptionsTest {

  private static final AllowDenyList EVERYTHING = AllowDenyList.allowingEverything();

  @Test
  void toolMode_mapsIncludedAndExcludedToolsToAllowedAndDenied() {
    final var filters =
        new McpClientToolModeFiltersConfiguration(
            new McpClientToolsFilterConfiguration(List.of("a", "b"), List.of("c")));

    final var options = toolMode(filters).createFilterOptions().orElseThrow();

    assertThat(options)
        .isEqualTo(
            new FilterOptions(
                new AllowDenyList(List.of("a", "b"), List.of("c")), EVERYTHING, EVERYTHING));
  }

  @Test
  void toolMode_allowsEverything_whenToolsFilterIsMissing() {
    final var filters = new McpClientToolModeFiltersConfiguration(castToNonNull(null));

    final var options = toolMode(filters).createFilterOptions().orElseThrow();

    assertThat(options).isEqualTo(new FilterOptions(EVERYTHING, EVERYTHING, EVERYTHING));
  }

  @Test
  void toolMode_returnsNoFilterOptions_whenFiltersAreMissing() {
    assertThat(toolMode(castToNonNull(null)).createFilterOptions()).isEmpty();
  }

  @Test
  void standalone_mapsIncludedAndExcludedOfEveryPrimitiveToAllowedAndDenied() {
    final var filters =
        new McpClientStandaloneFiltersConfiguration(
            new McpClientToolsFilterConfiguration(List.of("t1"), List.of("t2")),
            new McpClientResourcesFilterConfiguration(List.of("r1"), List.of("r2")),
            new McpClientPromptsFilterConfiguration(List.of("p1"), List.of("p2")));

    final var options = standalone(filters).createFilterOptions().orElseThrow();

    assertThat(options)
        .isEqualTo(
            new FilterOptions(
                new AllowDenyList(List.of("t1"), List.of("t2")),
                new AllowDenyList(List.of("r1"), List.of("r2")),
                new AllowDenyList(List.of("p1"), List.of("p2"))));
  }

  @Test
  void standalone_mapsOnlyIncludedToAllowed_forEveryPrimitive() {
    final var filters =
        new McpClientStandaloneFiltersConfiguration(
            new McpClientToolsFilterConfiguration(List.of("t"), castToNonNull(null)),
            new McpClientResourcesFilterConfiguration(List.of("r"), castToNonNull(null)),
            new McpClientPromptsFilterConfiguration(List.of("p"), castToNonNull(null)));

    final var options = standalone(filters).createFilterOptions().orElseThrow();

    assertThat(options)
        .isEqualTo(
            new FilterOptions(
                new AllowDenyList(List.of("t"), List.of()),
                new AllowDenyList(List.of("r"), List.of()),
                new AllowDenyList(List.of("p"), List.of())));
  }

  @Test
  void standalone_mapsOnlyExcludedToDenied_forEveryPrimitive() {
    final var filters =
        new McpClientStandaloneFiltersConfiguration(
            new McpClientToolsFilterConfiguration(castToNonNull(null), List.of("t")),
            new McpClientResourcesFilterConfiguration(castToNonNull(null), List.of("r")),
            new McpClientPromptsFilterConfiguration(castToNonNull(null), List.of("p")));

    final var options = standalone(filters).createFilterOptions().orElseThrow();

    assertThat(options)
        .isEqualTo(
            new FilterOptions(
                new AllowDenyList(List.of(), List.of("t")),
                new AllowDenyList(List.of(), List.of("r")),
                new AllowDenyList(List.of(), List.of("p"))));
  }

  @Test
  void standalone_keepsPrimitivesIndependent() {
    final var filters =
        new McpClientStandaloneFiltersConfiguration(
            castToNonNull(null),
            new McpClientResourcesFilterConfiguration(castToNonNull(null), List.of("r")),
            null);

    final var options = standalone(filters).createFilterOptions().orElseThrow();

    assertThat(options)
        .isEqualTo(
            new FilterOptions(EVERYTHING, new AllowDenyList(List.of(), List.of("r")), EVERYTHING));
  }

  @Test
  void standalone_returnsNoFilterOptions_whenFiltersAreMissing() {
    assertThat(standalone(castToNonNull(null)).createFilterOptions()).isEmpty();
  }

  private static ToolModeConfiguration toolMode(McpClientToolModeFiltersConfiguration filters) {
    return new ToolModeConfiguration(
        new McpClientOperationConfiguration("tools/call", Map.of()), null, filters);
  }

  private static StandaloneModeConfiguration standalone(
      McpClientStandaloneFiltersConfiguration filters) {
    return new StandaloneModeConfiguration(new ListToolsOperationConfiguration(), null, filters);
  }
}
