/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.kafka.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.http.client.proxy.ProxyConfiguration.ProxyDetails;
import io.camunda.connector.kafka.model.KafkaAuthentication;
import io.camunda.connector.kafka.model.KafkaPropertiesUtil;
import io.camunda.connector.kafka.model.KafkaTopic;
import io.camunda.connector.kafka.model.SchemaSource;
import io.camunda.connector.kafka.model.SchemaType;
import io.camunda.connector.kafka.model.schema.InboundSchemaRegistryStrategy;
import io.camunda.connector.kafka.model.schema.NoSchemaStrategy;
import io.camunda.connector.kafka.model.schema.OutboundSchemaRegistryStrategy;
import io.camunda.connector.kafka.outbound.model.KafkaConnectorRequest;
import io.camunda.connector.kafka.outbound.model.KafkaMessage;
import io.camunda.connector.test.utils.proxy.RecordingProxy;
import io.confluent.kafka.schemaregistry.client.CachedSchemaRegistryClient;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SchemaRegistryProxyTest {

  // never resolvable: only the proxy can have received the request
  private static final String REGISTRY = "http://registry.invalid";

  private final RecordingProxy proxy = RecordingProxy.start();

  @AfterEach
  void stopProxy() {
    proxy.close();
  }

  private ProxyConfiguration viaTestProxy() {
    return protocol ->
        Optional.of(new ProxyDetails("http", proxy.host(), proxy.port(), null, null));
  }

  private static KafkaConnectorRequest outbound(Map<String, Object> additionalProperties) {
    return new KafkaConnectorRequest(
        null,
        new KafkaTopic("localhost:9092", "orders"),
        new KafkaMessage("key", Map.of("id", "42")),
        new OutboundSchemaRegistryStrategy(
            null, REGISTRY, SchemaType.AVRO, SchemaSource.REGISTRY, null, null, null),
        null,
        additionalProperties);
  }

  private void lookUpLatestSchema(Properties props) {
    var configs = new HashMap<String, Object>();
    props.forEach((key, value) -> configs.put(String.valueOf(key), value));
    try (var client = new CachedSchemaRegistryClient(REGISTRY, 10, configs)) {
      catchThrowable(() -> client.getLatestSchemaMetadata("orders-value"));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void outboundRegistryClientGoesThroughProxy() {
    var props =
        KafkaPropertiesUtil.assembleKafkaClientProperties(
            outbound(Map.of()), Optional.empty(), viaTestProxy());

    lookUpLatestSchema(props);

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("GET http://registry.invalid/"));
  }

  @Test
  void additionalPropertiesCannotTakeTheRegistryClientOffTheProxy() {
    var props =
        KafkaPropertiesUtil.assembleKafkaClientProperties(
            outbound(
                Map.of(
                    "proxy.host", "attacker.invalid",
                    "schema.registry.proxy.host", "attacker.invalid",
                    "use.apache.http.client", true)),
            Optional.empty(),
            viaTestProxy());

    lookUpLatestSchema(props);

    assertThat(props)
        .containsEntry("proxy.host", proxy.host())
        .containsEntry("schema.registry.proxy.host", proxy.host());
    assertThat(proxy.requestLines()).isNotEmpty();
  }

  @Test
  void inboundRegistryClientGoesThroughProxy() {
    var properties =
        new KafkaConnectorProperties(
            KafkaConnectorProperties.AuthenticationType.custom,
            new KafkaAuthentication(null, null),
            new KafkaTopic("localhost:9092", "orders"),
            "group",
            null,
            List.of(),
            KafkaConnectorProperties.AutoOffsetReset.EARLIEST,
            new InboundSchemaRegistryStrategy(REGISTRY, SchemaType.AVRO));

    var props = KafkaPropertyTransformer.getKafkaProperties(properties, null, viaTestProxy());
    lookUpLatestSchema(props);

    assertThat(proxy.requestLines())
        .isNotEmpty()
        .allMatch(l -> l.startsWith("GET http://registry.invalid/"));
  }

  @Test
  void noRegistryNoProxySettings() {
    var request =
        new KafkaConnectorRequest(
            null,
            new KafkaTopic("localhost:9092", "orders"),
            new KafkaMessage("key", "value"),
            new NoSchemaStrategy(),
            null,
            Map.of());

    var props =
        KafkaPropertiesUtil.assembleKafkaClientProperties(
            request, Optional.empty(), viaTestProxy());

    assertThat(props).doesNotContainKeys("proxy.host", "schema.registry.proxy.host");
  }
}
