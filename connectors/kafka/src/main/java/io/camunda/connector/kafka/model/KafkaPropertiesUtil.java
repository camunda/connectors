/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. Licensed under a proprietary license.
 * See the License.txt file for more information. You may not use this file
 * except in compliance with the proprietary license.
 */
package io.camunda.connector.kafka.model;

import io.camunda.connector.api.error.ConnectorInputException;
import io.camunda.connector.http.client.proxy.EnvironmentProxyConfiguration;
import io.camunda.connector.http.client.proxy.NonProxyHosts;
import io.camunda.connector.http.client.proxy.ProxyConfiguration;
import io.camunda.connector.kafka.model.schema.AvroInlineSchemaStrategy;
import io.camunda.connector.kafka.model.schema.OutboundSchemaRegistryStrategy;
import io.camunda.connector.kafka.outbound.model.KafkaConnectorRequest;
import io.camunda.connector.kafka.outbound.model.ResolvedSchema;
import io.confluent.kafka.schemaregistry.client.SchemaRegistryClientConfig;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import io.confluent.kafka.serializers.json.KafkaJsonSchemaSerializer;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import org.apache.commons.lang3.StringUtils;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.SaslConfigs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class KafkaPropertiesUtil {

  private static final Logger LOG = LoggerFactory.getLogger(KafkaPropertiesUtil.class);

  private static final String SCHEMA_REGISTRY_URL = "schema.registry.url";
  private static final String SCHEMA_REGISTRY_PREFIX = "schema.registry.";

  private static final String SESSION_TIMEOUT_MS_RECOMMENDED_VALUE = "45000";
  private static final String DEFAULT_API_TIMEOUT_MS = "60000";
  private static final String HEARTBEAT_INTERVAL_MS = "3000";
  private static final String DELIVERY_TIMEOUT_MS_RECOMMENDED_VALUE = "45000";
  private static final String LINGER_MS = "0";
  private static final String REQUEST_TIMEOUT_MS = "30000";
  private static final String MAX_BLOCK_MS_RECOMMENDED_VALUE = "60000";
  private static final String CLIENT_DNS_LOOKUP_RECOMMENDED_VALUE = "use_all_dns_ips";
  private static final String ACKS_RECOMMENDED_VALUE = "all";
  private static final String METADATA_CLUSTER_CHECK_ENABLE_RECOMMENDED_VALUE = "false";

  private static final String SASL_JAAS_CONFIG_VALUE =
      "org.apache.kafka.common.security.plain.PlainLoginModule   required username='%s'   password='%s';";

  private static final String SECURITY_PROTOCOL_VALUE = "SASL_SSL"; // default value
  private static final String SASL_MECHANISM_VALUE = "PLAIN"; // default value
  private static final String STRING_SERIALIZER =
      "org.apache.kafka.common.serialization.StringSerializer";
  private static final String BYTE_ARRAY_SERIALIZER =
      "org.apache.kafka.common.serialization.ByteArraySerializer";

  private KafkaPropertiesUtil() {}

  // Kafka client is built using java.utils.Properties.
  // This method creates properties required to establish connection and produce messages.
  public static Properties assembleKafkaClientProperties(KafkaConnectorRequest request) {
    return assembleKafkaClientProperties(request, Optional.empty());
  }

  public static Properties assembleKafkaClientProperties(
      KafkaConnectorRequest request, Optional<ResolvedSchema> resolvedSchema) {
    // the schema registry client uses HttpURLConnection, which cannot reach a proxy served over
    // TLS, so the PLAIN variables take precedence
    return assembleKafkaClientProperties(
        request, resolvedSchema, EnvironmentProxyConfiguration.withPlainProxySupport());
  }

  public static Properties assembleKafkaClientProperties(
      KafkaConnectorRequest request,
      Optional<ResolvedSchema> resolvedSchema,
      ProxyConfiguration proxyConfiguration) {
    Properties props = new Properties();

    // Step 1: collect properties directly from the form
    if (request.authentication() != null) {
      Properties authProps =
          KafkaPropertiesUtil.produceAuthenticationProperties(request.authentication());
      props.putAll(authProps);
    }
    Properties topicProps = new Properties();
    topicProps.setProperty(
        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, request.topic().bootstrapServers());
    props.putAll(topicProps);

    if (request.message() != null) { // can be valid in case of inbound
      Properties messageProps = new Properties();
      messageProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, STRING_SERIALIZER);
      switch (request.schemaStrategy()) {
        case AvroInlineSchemaStrategy ignored:
          messageProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, BYTE_ARRAY_SERIALIZER);
          break;
        case OutboundSchemaRegistryStrategy strategy:
          messageProps.put(SCHEMA_REGISTRY_URL, strategy.getSchemaRegistryUrl());
          var serializer =
              switch (strategy.getSchemaType()) {
                case AVRO -> KafkaAvroSerializer.class;
                case JSON -> KafkaJsonSchemaSerializer.class;
              };
          messageProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, serializer);
          break;
        default:
          messageProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, STRING_SERIALIZER);
      }
      props.putAll(messageProps);
    }

    // Step 2: set default recommended properties
    // See the list of possible values at org.apache.kafka.clients.producer.ProducerConfig
    props.put(CommonClientConfigs.SESSION_TIMEOUT_MS_CONFIG, SESSION_TIMEOUT_MS_RECOMMENDED_VALUE);
    props.put(ProducerConfig.CLIENT_DNS_LOOKUP_CONFIG, CLIENT_DNS_LOOKUP_RECOMMENDED_VALUE);
    props.put(ProducerConfig.ACKS_CONFIG, ACKS_RECOMMENDED_VALUE);
    props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, DELIVERY_TIMEOUT_MS_RECOMMENDED_VALUE);
    props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, MAX_BLOCK_MS_RECOMMENDED_VALUE);
    props.put(ProducerConfig.LINGER_MS_CONFIG, LINGER_MS);
    props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, REQUEST_TIMEOUT_MS);
    props.put(ConsumerConfig.HEARTBEAT_INTERVAL_MS_CONFIG, HEARTBEAT_INTERVAL_MS);
    props.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, DEFAULT_API_TIMEOUT_MS);
    // Azure Event Hubs closes connections whose ApiVersions request carries the cluster check
    // fields (KIP-1242), so clients can never join a group or reach a partition leader
    props.put(
        CommonClientConfigs.METADATA_CLUSTER_CHECK_ENABLE_CONFIG,
        METADATA_CLUSTER_CHECK_ENABLE_RECOMMENDED_VALUE);

    // Step 3: override properties provided by the client
    if (request.additionalProperties() != null && !request.additionalProperties().isEmpty()) {
      KafkaAdditionalPropertiesValidator.validate(request.additionalProperties());
      props.putAll(request.additionalProperties());
    }

    // Step 4: "From registry" must use exactly the resolved schema and never register, so these
    // win over additional properties
    resolvedSchema.ifPresent(resolved -> {
      props.put("auto.register.schemas", false);
      props.put("use.latest.version", false);
      props.put("use.schema.id", resolved.id());
      props.put("value.subject.name.strategy", FixedSubjectNameStrategy.class.getName());
      props.put(FixedSubjectNameStrategy.SUBJECT_CONFIG, resolved.subject());
    });

    // Step 5: the schema registry client must go through the connector HTTP proxy, so these win
    // over additional properties
    applySchemaRegistryProxy(props, proxyConfiguration);

    return props;
  }

  /**
   * Routes the schema registry client through the connector HTTP proxy. The client reads its
   * settings both with and without the {@code schema.registry.} prefix, so both are set. Kafka
   * broker connections are raw TCP and are not affected.
   */
  public static void applySchemaRegistryProxy(
      Properties props, ProxyConfiguration proxyConfiguration) {
    Object urls = props.get(SCHEMA_REGISTRY_URL);
    if (urls == null) {
      return;
    }
    URI registry = firstRegistryUrl(urls);
    if (registry != null
        && registry.getHost() != null
        && NonProxyHosts.isNonProxyHost(registry.getHost())) {
      return;
    }
    String scheme =
        registry != null && registry.getScheme() != null
            ? registry.getScheme()
            : ProxyConfiguration.SCHEME_HTTPS;
    proxyConfiguration
        .getProxyDetails(scheme)
        .ifPresent(details -> {
          if (details.hasCredentials()) {
            LOG.warn(
                "The schema registry client does not support proxy authentication; requests to the"
                    + " proxy are sent without credentials");
          }
          for (String prefix : List.of("", SCHEMA_REGISTRY_PREFIX)) {
            props.put(prefix + SchemaRegistryClientConfig.PROXY_HOST, details.host());
            props.put(prefix + SchemaRegistryClientConfig.PROXY_PORT, details.port());
          }
        });
  }

  // the serializer accepts a single URL, a comma separated string or a list
  private static URI firstRegistryUrl(Object urls) {
    String first =
        urls instanceof Collection<?> list
            ? list.stream().findFirst().map(String::valueOf).orElse(null)
            : String.valueOf(urls).split(",", -1)[0];
    if (first == null || first.isBlank()) {
      return null;
    }
    try {
      return URI.create(first.trim());
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  public static Properties produceAuthenticationProperties(KafkaAuthentication authentication) {
    Properties authProps = new Properties();
    // Both username and password arrived empty thus not setting security config.
    if (StringUtils.isBlank(authentication.username())
        && StringUtils.isBlank(authentication.password())) {
      return authProps;
    }
    if (!StringUtils.isBlank(authentication.username())
        && !StringUtils.isBlank(authentication.password())) {
      authProps.put(
          SaslConfigs.SASL_JAAS_CONFIG,
          String.format(
              SASL_JAAS_CONFIG_VALUE,
              escapeJaasOptionValue(authentication.username()),
              escapeJaasOptionValue(authentication.password())));
      authProps.put(CommonClientConfigs.SECURITY_PROTOCOL_CONFIG, SECURITY_PROTOCOL_VALUE);
      authProps.put(SaslConfigs.SASL_MECHANISM, SASL_MECHANISM_VALUE);
    } else {
      throw new ConnectorInputException(
          new RuntimeException("Username / password pair is required"));
    }
    return authProps;
  }

  private static String escapeJaasOptionValue(String value) {
    return value
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
        .replace("\t", "\\t");
  }
}
