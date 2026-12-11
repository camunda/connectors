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
package io.camunda.connector.e2e.documents;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.app.TestConnectorRuntimeApplication;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeTaskDefinition;
import java.io.File;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Applies generated templates whose document field sits below another field and checks, on the
 * engine with its default (combined) input mapping mode, that the hidden composer builds the
 * document from its helper fields (camunda/connectors#10618). The task type is replaced so no
 * connector runs; the test reads the activated job's variables instead.
 */
@SpringBootTest(
    classes = {TestConnectorRuntimeApplication.class},
    properties = {
      "spring.main.allow-bean-definition-overriding=true",
      "camunda.connector.webhook.enabled=false",
      "camunda.connector.polling.enabled=false"
    },
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@CamundaSpringProcessTest
@SlowTest
class DocumentTemplateInputMappingTests {

  private static final String JOB_TYPE = "document-template-probe";
  private static final String TASK_ID = "task";

  private static final Map<String, Object> INLINE_DOCUMENT =
      Map.of(
          "camunda.document.type",
          "inline",
          "content",
          "hello",
          "name",
          "hello.txt",
          "contentType",
          "text/plain");

  @TempDir File tempDir;
  @Autowired CamundaClient camundaClient;

  /** A list of documents one level down: {@code data.documents}. */
  @Test
  void slack_singleInlineDocument() {
    var template =
        ElementTemplate.from(
                "../../connectors/slack/element-templates/slack-outbound-connector.json")
            .property("data_documents_documentMode", "single")
            .property("data_documents_single_documentSource", "inline")
            .property("data_documents_single_inline_content", "hello")
            .property("data_documents_single_inline_fileName", "hello.txt")
            .property("data_documents_single_inline_contentType", "text/plain");

    var data = activateJob(template).get("data");

    assertThat(data).extracting("documents").isEqualTo(List.of(INLINE_DOCUMENT));
  }

  @Test
  void slack_multipleDocuments() {
    var template =
        ElementTemplate.from(
                "../../connectors/slack/element-templates/slack-outbound-connector.json")
            .property("data_documents_documentMode", "multiple")
            .property("data_documents_multiple_expression", "=[{name: \"a\"}, {name: \"b\"}]");

    var data = activateJob(template).get("data");

    assertThat(data)
        .extracting("documents")
        .isEqualTo(List.of(Map.of("name", "a"), Map.of("name", "b")));
  }

  /** A list of documents two levels down: {@code data.smtpAction.attachments}. */
  @Test
  void email_singleInlineAttachment() {
    var template =
        ElementTemplate.from(
                "../../connectors/email/element-templates/email-outbound-connector.json")
            .property("data_smtpAction_attachments_documentMode", "single")
            .property("data_smtpAction_attachments_single_documentSource", "inline")
            .property("data_smtpAction_attachments_single_inline_content", "hello")
            .property("data_smtpAction_attachments_single_inline_fileName", "hello.txt")
            .property("data_smtpAction_attachments_single_inline_contentType", "text/plain");

    var data = activateJob(template).get("data");

    assertThat(data)
        .extracting("smtpAction")
        .extracting("attachments")
        .isEqualTo(List.of(INLINE_DOCUMENT));
  }

  /** A single document one level down: {@code action.document}. */
  @Test
  void awsS3_singleInlineDocument() {
    var template =
        ElementTemplate.from(
                "../../connectors/aws/aws-s3/element-templates/aws-s3-outbound-connector.json")
            .property("action_document_documentSource", "inline")
            .property("action_document_inline_content", "hello")
            .property("action_document_inline_fileName", "hello.txt")
            .property("action_document_inline_contentType", "text/plain");

    var action = activateJob(template).get("action");

    assertThat(action).extracting("document").isEqualTo(INLINE_DOCUMENT);
  }

  private Map<String, Object> activateJob(ElementTemplate template) {
    var model =
        Bpmn.createProcess().executable().startEvent().serviceTask(TASK_ID).endEvent().done();
    var applied =
        new BpmnFile(model)
            .writeToFile(new File(tempDir, "test.bpmn"))
            .apply(
                template.writeTo(new File(tempDir, "template.json")),
                TASK_ID,
                new File(tempDir, "result.bpmn"));

    ZeebeTest.with(camundaClient).deploy(withJobType(applied)).createInstance();

    var job = new AtomicReference<ActivatedJob>();
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .until(() -> {
          var jobs =
              camundaClient
                  .newActivateJobsCommand()
                  .jobType(JOB_TYPE)
                  .maxJobsToActivate(1)
                  .send()
                  .join()
                  .getJobs();
          jobs.stream().findFirst().ifPresent(job::set);
          return job.get() != null;
        });
    return job.get().getVariablesAsMap();
  }

  private static BpmnModelInstance withJobType(BpmnModelInstance model) {
    model.getModelElementsByType(ZeebeTaskDefinition.class).forEach(t -> t.setType(JOB_TYPE));
    return model;
  }
}
