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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.camunda.connector.runtime.app.TestConnectorRuntimeApplication;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * PR review thread on #8991 (PRRT_kwDOIGZYus6j3xS-): {@link WebhookConnectorAutoConfiguration}'s
 * {@code MappingJackson2HttpMessageConverter} is the only one Spring MVC has for {@code
 * application/json} in this app, so it also governs every other controller's {@code @RequestBody}
 * binding, while the webhook controller itself reads its own payload as raw bytes and never goes
 * through this converter. Confirms a discriminator-shaped value for a plain {@code String} field is
 * not live-dispatched during binding, closing the bypass this converter previously opened by
 * reusing a mapper built for a different, allow-list-protected purpose
 * (security-testing-findings#275). No production controller binds a request body today, so the test
 * binds through its own.
 */
@SpringBootTest(
    classes = {
      TestConnectorRuntimeApplication.class,
      WebhookJackson2HttpMessageConverterTest.EchoController.class
    })
@AutoConfigureMockMvc
class WebhookJackson2HttpMessageConverterTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void aDiscriminatorShapedRequestBodyFieldIsNotLiveDispatchedDuringHttpBinding() throws Exception {
    // A dispatching mapper would bind value as "dGVzdA==" -- base64("test") -- before the
    // controller ran. A plain String field cannot accept a JSON object once the converter's mapper
    // registers no dispatching deserializer for String.class, so binding fails outright (a
    // type-mismatch 5xx here) instead of ever reaching the executor.
    String body =
        """
        {"value":{"camunda.function.type":"base64","params":["test"]}}\
        """;

    mockMvc
        .perform(post(EchoController.PATH).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().is5xxServerError());

    assertThat(EchoController.CALLED).isFalse();
  }

  @RestController
  static class EchoController {

    static final String PATH = "/test/request-body-binding";
    static final AtomicBoolean CALLED = new AtomicBoolean();

    record Payload(String value) {}

    @PostMapping(PATH)
    String echo(@RequestBody Payload payload) {
      CALLED.set(true);
      return payload.value();
    }
  }
}
