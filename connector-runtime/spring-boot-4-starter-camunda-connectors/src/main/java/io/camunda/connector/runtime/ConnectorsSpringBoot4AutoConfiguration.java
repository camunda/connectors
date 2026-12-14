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
package io.camunda.connector.runtime;

import io.camunda.connector.document.jackson.JacksonModuleDocumentSerializer;
import io.camunda.connector.jackson.ConnectorsObjectMapperSupplier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

/**
 * Spring Boot 4 only. Spring Boot 4 configures Spring MVC with Jackson 3 by default. The connectors
 * runtime on 8.8 uses Jackson 2, so webhook responses (for example documents) need a Jackson 2
 * converter. On Spring Boot 3, Spring MVC builds this converter from the unqualified {@code
 * ObjectMapper} bean instead. Same bean as {@code WebhookConnectorAutoConfiguration} on 8.9: the
 * mapper only has document serialization, never the intrinsic function dispatch (see
 * security-testing-findings#275).
 */
@AutoConfiguration(
    before = WebhookConnectorAutoConfiguration.class,
    beforeName =
        "org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration")
@ConditionalOnProperty(
    prefix = "camunda.connector.webhook",
    name = "enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ConnectorsSpringBoot4AutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  public MappingJackson2HttpMessageConverter jackson2HttpMessageConverter() {
    var mapper =
        ConnectorsObjectMapperSupplier.getCopy()
            .registerModule(new JacksonModuleDocumentSerializer());
    return new MappingJackson2HttpMessageConverter(mapper);
  }
}
