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
package io.camunda.connector.e2e.agenticai;

import io.camunda.client.CamundaClient;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStore;
import io.camunda.connector.runtime.core.document.store.CamundaDocumentStoreImpl;
import io.camunda.connector.runtime.core.document.store.InMemoryDocumentStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

/**
 * The document store of the tests: the in-memory store, or with the profile {@value
 * #CLUSTER_DOCUMENT_STORE_PROFILE} the document store of the cluster, which answers 404 for a
 * document that was deleted or has expired.
 */
@TestConfiguration
public class CamundaDocumentTestConfiguration {

  public static final String CLUSTER_DOCUMENT_STORE_PROFILE = "cluster-document-store";

  @Bean
  @Primary
  @Profile("!" + CLUSTER_DOCUMENT_STORE_PROFILE)
  public CamundaDocumentStore camundaDocumentStore() {
    return InMemoryDocumentStore.INSTANCE;
  }

  @Bean
  @Primary
  @Profile(CLUSTER_DOCUMENT_STORE_PROFILE)
  public CamundaDocumentStore clusterDocumentStore(CamundaClient camundaClient) {
    return new CamundaDocumentStoreImpl(camundaClient);
  }
}
