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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.camunda.connector.api.error.ConnectorException;
import io.camunda.connector.api.secret.SecretContext;
import io.camunda.connector.api.secret.SecretProvider;
import io.camunda.connector.secret.providers.AbstractSecretProvider;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

public class AwsSecretProviderTest {
  private static final SecretContext CONTEXT = new SecretContext("tenant", "process");

  @Test
  void sharesOneLoadAcrossNamesIncludingMissingEntries() {
    var provider = new FakeProvider();
    assertThat(provider.getSecret("first", CONTEXT)).isEqualTo("one");
    assertThat(provider.getSecret("missing", CONTEXT)).isNull();
    assertThat(provider.getSecret("second", CONTEXT)).isEqualTo("two");
    assertThat(provider.loads).isOne();
  }

  @Test
  void malformedResponseDoesNotPoisonTheCache() {
    var provider = new FakeProvider();
    provider.response = "{";
    assertThatThrownBy(() -> provider.getSecret("first", CONTEXT))
        .isInstanceOf(ConnectorException.class);

    provider.response = "{\"first\":\"recovered\"}";
    assertThat(provider.getSecret("first", CONTEXT)).isEqualTo("recovered");
    assertThat(provider.loads).isEqualTo(2);
  }

  private static final class FakeProvider extends AbstractSecretProvider {
    private String response = "{\"first\":\"one\",\"second\":\"two\"}";
    private int loads;

    FakeProvider() {
      super("cluster", "project", "prefix");
    }

    @Override
    protected String loadSecrets(String cluster, String project, String prefix, Logger logger) {
      loads++;
      return response;
    }

    @Override
    public void close() {}
  }

  @Test
  public void shouldFindSecretProviderImpl() {
    var a = ServiceLoader.load(SecretProvider.class);
    assertEquals(1, a.stream().count());
  }

  @Test
  public void stsShouldBeOnClasspathForIrsaSupport() {
    // AwsSecretProvider uses DefaultCredentialsProvider which includes
    // WebIdentityTokenFileCredentialsProvider (IRSA) only when software.amazon.awssdk:sts
    // is on the classpath. Without it IRSA is silently skipped.
    assertThatCode(() -> Class.forName("software.amazon.awssdk.services.sts.StsClient"))
        .as("software.amazon.awssdk:sts must be on the classpath for IRSA support")
        .doesNotThrowAnyException();
  }
}
