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
package io.camunda.connector.e2e.intercom;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.camunda.process.test.api.CamundaAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.camunda.client.CamundaClient;
import io.camunda.connector.e2e.BpmnFile;
import io.camunda.connector.e2e.ElementTemplate;
import io.camunda.connector.e2e.ZeebeTest;
import io.camunda.connector.e2e.app.TestConnectorRuntimeApplication;
import io.camunda.connector.test.utils.annotation.SlowTest;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.io.File;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Applies the real Intercom element template to service tasks and runs them against a WireMock
 * stand-in for the Intercom API.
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
class IntercomTests {

  private static final String ELEMENT_TEMPLATE_PATH =
      "../../connectors/intercom/element-templates/intercom-connector.json";
  private static final String TOKEN = "inline-access-token";
  private static final String CREDENTIAL_TOKEN = "credential-access-token";
  private static final String CONTACT_ID = "6762f0ad1bb69f9f2193bb62";
  private static final String CONVERSATION_ID = "215467493583812";
  private static final String ADMIN_ID = "991267459";
  private static final long ADMIN_ID_NUMBER = 991267459L;

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @TempDir File tempDir;

  @Autowired CamundaClient camundaClient;

  @Test
  void createContactSendsOnlyTheFieldsThatAreSet() {
    wm.stubFor(
        intercom(post(urlPathEqualTo("/contacts")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "role": "user",
                      "email": "ada@example.com",
                      "external_id": "C-42",
                      "custom_attributes": {"onboarding_status": "started"}
                    }\
                    """))
            .willReturn(okJson("{\"type\": \"contact\", \"id\": \"%s\"}".formatted(CONTACT_ID))));

    File createContact =
        template("CreateContact")
            .property("CreateContact_email", "=customerEmail")
            .property("CreateContact_externalId", "C-42")
            .property("CreateContact_customAttributes", "={onboarding_status: \"started\"}")
            .property("resultExpression", "={contactId: response.body.id}")
            .writeTo(new File(tempDir, "create-contact.json"));

    // Process variables named like the empty fields must not be sent. One named like the empty
    // credential chooser must not replace the inline token, and one named like the REST
    // connector's credential input must not replace either.
    var test =
        run(
            apply(singleTask("createContact"), createContact, "createContact"),
            Map.of(
                "customerEmail",
                "ada@example.com",
                "name",
                "Someone Else",
                "phone",
                "+15550100",
                "serviceAuthenticationConfiguration",
                Map.of("authentication", Map.of("type", "bearer", "token", "unrelated-token")),
                "authenticationConfiguration",
                Map.of(
                    "url",
                    "https://example.com",
                    "authentication",
                    Map.of("type", "bearer", "token", "unrelated-token"))));

    assertThat(test.getProcessInstanceEvent()).hasVariable("contactId", CONTACT_ID);
    assertThat(wm.getAllServeEvents().getFirst().getRequest().getQueryParams()).isEmpty();
  }

  @Test
  void searchUpdateAndNoteAContactWithTheReusableCredential() {
    wm.stubFor(
        intercom(post(urlPathEqualTo("/contacts/search")), CREDENTIAL_TOKEN)
            .withQueryParam("escape_identity", equalTo("false"))
            .withRequestBody(
                equalToJson(
                    """
                    {"query": {"field": "email", "operator": "=", "value": "ada@example.com"}}\
                    """))
            .willReturn(
                okJson(
                    """
                    {"type": "list", "total_count": 1, "data": [{"type": "contact", "id": "%s"}]}\
                    """
                        .formatted(CONTACT_ID))));
    wm.stubFor(
        intercom(put(urlPathEqualTo("/contacts/" + CONTACT_ID)), CREDENTIAL_TOKEN)
            .withRequestBody(
                equalToJson("{\"custom_attributes\": {\"onboarding_status\": \"completed\"}}"))
            .willReturn(okJson("{\"type\": \"contact\", \"id\": \"%s\"}".formatted(CONTACT_ID))));
    wm.stubFor(
        intercom(post(urlPathEqualTo("/contacts/" + CONTACT_ID + "/notes")), CREDENTIAL_TOKEN)
            .withRequestBody(
                equalToJson(
                    "{\"body\": \"Onboarding completed\", \"admin_id\": \"%s\"}"
                        .formatted(ADMIN_ID)))
            .willReturn(okJson("{\"type\": \"note\", \"id\": \"17495962\"}")));

    File search =
        credentialTemplate("SearchContacts")
            .property(
                "SearchContacts_query", "{field: \"email\", operator: \"=\", value: customerEmail}")
            .property("resultExpression", "={contactId: response.body.data[1].id}")
            .writeTo(new File(tempDir, "search.json"));
    File update =
        credentialTemplate("UpdateContact")
            .property("UpdateContact_path_contact_id", "=contactId")
            .property("UpdateContact_customAttributes", "={onboarding_status: \"completed\"}")
            .writeTo(new File(tempDir, "update.json"));
    File note =
        credentialTemplate("createNote")
            .property("createNote_path_contact_id", "=contactId")
            .property("createNote_noteText", "Onboarding completed")
            .property("createNote_adminId", "=adminId")
            .property("resultExpression", "={noteId: response.body.id}")
            .writeTo(new File(tempDir, "note.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("search")
            .serviceTask("update")
            .serviceTask("note")
            .endEvent()
            .done();
    model = apply(model, search, "search");
    model = apply(model, update, "update");
    model = apply(model, note, "note");

    // A url process variable must not replace the credential's host. A body process variable must
    // not become a request body. The admin ID is a number variable and is sent as a string.
    var test =
        run(
            model,
            Map.of(
                "customerEmail",
                "ada@example.com",
                "adminId",
                ADMIN_ID_NUMBER,
                "url",
                "https://example.com/elsewhere",
                "body",
                Map.of("role", "lead")));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("contactId", CONTACT_ID)
        .hasVariable("noteId", "17495962");
  }

  @Test
  void sendMessageSendsAnEmailFromAnAdmin() {
    wm.stubFor(
        intercom(post(urlPathEqualTo("/messages")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "message_type": "email",
                      "from": {"type": "admin", "id": "%s"},
                      "to": {"type": "user", "id": "%s"},
                      "subject": "Your order shipped",
                      "template": "personal",
                      "body": "Hi Ada, your order is on its way."
                    }\
                    """
                        .formatted(ADMIN_ID, CONTACT_ID)))
            .willReturn(okJson("{\"type\": \"user_message\", \"id\": \"403918330\"}")));

    File sendMessage =
        template("createMessage")
            .property("createMessage_messageType", "email")
            .property("createMessage_adminId", ADMIN_ID)
            .property("createMessage_recipientId", CONTACT_ID)
            .property("createMessage_subject", "Your order shipped")
            .property("createMessage_emailTemplate", "personal")
            .property(
                "createMessage_messageText",
                "=\"Hi \" + firstName + \", your order is on its way.\"")
            .property("resultExpression", "={messageId: response.body.id}")
            .writeTo(new File(tempDir, "message.json"));

    var test = run(apply(singleTask("send"), sendMessage, "send"), Map.of("firstName", "Ada"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("messageId", "403918330");
  }

  @Test
  void triageAConversationThenReplyAndClose() {
    wm.stubFor(
        intercom(post(urlPathEqualTo("/conversations/search")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "query": {"operator": "AND", "value": [
                        {"field": "contact_ids", "operator": "=", "value": "%s"},
                        {"field": "state", "operator": "=", "value": "open"}
                      ]},
                      "pagination": {"per_page": 5}
                    }\
                    """
                        .formatted(CONTACT_ID)))
            .willReturn(
                okJson(
                    "{\"type\": \"conversation.list\", \"conversations\": [{\"id\": \"%s\"}]}"
                        .formatted(CONVERSATION_ID))));
    wm.stubFor(
        intercom(get(urlPathEqualTo("/conversations/" + CONVERSATION_ID)), TOKEN)
            .withQueryParam("display_as", equalTo("plaintext"))
            .willReturn(
                okJson(
                    """
                    {"type": "conversation", "id": "%s",
                     "source": {"body": "Where is my refund?"}}\
                    """
                        .formatted(CONVERSATION_ID))));
    wm.stubFor(
        intercom(post(urlPathEqualTo("/conversations/" + CONVERSATION_ID + "/reply")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {"message_type": "comment", "type": "admin", "admin_id": "%s",
                     "body": "Your refund was approved."}\
                    """
                        .formatted(ADMIN_ID)))
            .willReturn(
                okJson("{\"type\": \"conversation\", \"id\": \"%s\"}".formatted(CONVERSATION_ID))));
    wm.stubFor(
        intercom(post(urlPathEqualTo("/conversations/" + CONVERSATION_ID + "/parts")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {"message_type": "close", "type": "admin", "admin_id": "%s"}\
                    """
                        .formatted(ADMIN_ID)))
            .willReturn(
                okJson(
                    "{\"type\": \"conversation\", \"id\": \"%s\", \"state\": \"closed\"}"
                        .formatted(CONVERSATION_ID))));

    File search =
        template("searchConversations")
            .property(
                "searchConversations_query",
                "{operator: \"AND\", value: [{field: \"contact_ids\", operator: \"=\", value:"
                    + " contactId}, {field: \"state\", operator: \"=\", value: \"open\"}]}")
            .property("searchConversations_perPage", "5")
            .property("resultExpression", "={conversationId: response.body.conversations[1].id}")
            .writeTo(new File(tempDir, "search.json"));
    File read =
        template("retrieveConversation")
            .property("retrieveConversation_path_conversation_id", "=conversationId")
            .property("retrieveConversation_displayAs", "plaintext")
            .property("resultExpression", "={question: response.body.source.body}")
            .writeTo(new File(tempDir, "read.json"));
    File reply =
        template("replyConversation")
            .property("replyConversation_path_conversation_id", "=conversationId")
            .property("replyConversation_adminId", ADMIN_ID)
            .property("replyConversation_replyText", "Your refund was approved.")
            .writeTo(new File(tempDir, "reply.json"));
    File close =
        template("manageConversation")
            .property("manageConversation_path_conversation_id", "=conversationId")
            .property("manageConversation_action", "close")
            .property("manageConversation_adminId", ADMIN_ID)
            .property("resultExpression", "={state: response.body.state}")
            .writeTo(new File(tempDir, "close.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("search")
            .serviceTask("read")
            .serviceTask("reply")
            .serviceTask("close")
            .endEvent()
            .done();
    model = apply(model, search, "search");
    model = apply(model, read, "read");
    model = apply(model, reply, "reply");
    model = apply(model, close, "close");

    // Process variables named like the fields of other close actions must not be sent.
    var test =
        run(
            model,
            Map.of(
                "contactId",
                CONTACT_ID,
                "assigneeId",
                "814860",
                "snoozedUntil",
                1767225600,
                "display_as",
                "html"));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("conversationId", CONVERSATION_ID)
        .hasVariable("question", "Where is my refund?")
        .hasVariable("state", "closed");
  }

  @Test
  void assignAConversationToATeamWithAMessage() {
    wm.stubFor(
        intercom(post(urlPathEqualTo("/conversations/" + CONVERSATION_ID + "/parts")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {"message_type": "assignment", "type": "admin", "admin_id": "%s",
                     "assignee_id": "814860", "body": "Over to billing"}\
                    """
                        .formatted(ADMIN_ID)))
            .willReturn(
                okJson(
                    "{\"type\": \"conversation\", \"id\": \"%s\", \"team_assignee_id\": 814860}"
                        .formatted(CONVERSATION_ID))));

    File assign =
        template("manageConversation")
            .property("manageConversation_path_conversation_id", CONVERSATION_ID)
            .property("manageConversation_action", "assignment")
            .property("manageConversation_adminId", ADMIN_ID)
            .property("manageConversation_assigneeId", "814860")
            .property("manageConversation_messageText", "Over to billing")
            .property("resultExpression", "={teamId: response.body.team_assignee_id}")
            .writeTo(new File(tempDir, "assign.json"));

    // A snoozedUntil process variable must not be sent with an assignment, and an assigneeType
    // one must not change the type: Intercom tells admin from team by the assignee ID.
    var test =
        run(
            apply(singleTask("assign"), assign, "assign"),
            Map.of("snoozedUntil", 1767225600, "assigneeType", "team"));

    assertThat(test.getProcessInstanceEvent()).hasVariable("teamId", 814860);
  }

  @Test
  void createGetAndUpdateATicket() {
    wm.stubFor(
        intercom(post(urlPathEqualTo("/tickets")), TOKEN)
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "ticket_type_id": "1234",
                      "contacts": [{"email": "ada@example.com"}],
                      "ticket_attributes": {"_default_title_": "Refund for order 42"}
                    }\
                    """))
            .willReturn(okJson("{\"type\": \"ticket\", \"id\": \"642\"}")));
    wm.stubFor(
        intercom(get(urlPathEqualTo("/tickets/642")), TOKEN)
            .willReturn(
                okJson(
                    """
                    {"type": "ticket", "id": "642",
                     "ticket_state": {"category": "submitted", "id": "7490"}}\
                    """)));
    wm.stubFor(
        intercom(put(urlPathEqualTo("/tickets/642")), TOKEN)
            .withRequestBody(
                equalToJson(
                    "{\"ticket_state_id\": \"7493\", \"admin_id\": %s}".formatted(ADMIN_ID)))
            .willReturn(
                okJson(
                    """
                    {"type": "ticket", "id": "642",
                     "ticket_state": {"category": "resolved", "id": "7493"}}\
                    """)));

    File create =
        template("createTicket")
            .property("createTicket_ticketTypeId", "1234")
            .property("createTicket_contacts", "[{email: customerEmail}]")
            .property(
                "createTicket_ticketAttributes",
                "{\"_default_title_\": \"Refund for order \" + string(orderId)}")
            .property("resultExpression", "={ticketId: response.body.id}")
            .writeTo(new File(tempDir, "create.json"));
    File read =
        template("getTicket")
            .property("getTicket_path_ticket_id", "=ticketId")
            .property("resultExpression", "={category: response.body.ticket_state.category}")
            .writeTo(new File(tempDir, "get.json"));
    File update =
        template("updateTicket")
            .property("updateTicket_path_ticket_id", "=ticketId")
            .property("updateTicket_ticketStateId", "7493")
            .property("updateTicket_adminId", ADMIN_ID)
            .property("resultExpression", "={newCategory: response.body.ticket_state.category}")
            .writeTo(new File(tempDir, "update.json"));

    BpmnModelInstance model =
        Bpmn.createProcess()
            .executable()
            .startEvent()
            .serviceTask("create")
            .serviceTask("get")
            .serviceTask("update")
            .endEvent()
            .done();
    model = apply(model, create, "create");
    model = apply(model, read, "get");
    model = apply(model, update, "update");

    var test =
        run(
            model,
            Map.of(
                "customerEmail", "ada@example.com", "orderId", 42, "ticketAttributes", Map.of()));

    assertThat(test.getProcessInstanceEvent())
        .hasVariable("ticketId", "642")
        .hasVariable("category", "submitted")
        .hasVariable("newCategory", "resolved");
  }

  @Test
  void anUnauthorizedTokenRaisesAnIncident() {
    wm.stubFor(
        intercom(get(urlPathEqualTo("/tickets/642")), TOKEN)
            .willReturn(
                aResponse()
                    .withStatus(401)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"type": "error.list", "errors": [{"code": "unauthorized",
                         "message": "Access Token Invalid"}]}\
                        """)));

    File read =
        template("getTicket")
            .property("getTicket_path_ticket_id", "642")
            .writeTo(new File(tempDir, "unauthorized.json"));

    ZeebeTest.with(camundaClient)
        .deploy(apply(singleTask("get"), read, "get"))
        .createInstance()
        .waitForActiveIncidents();

    // The incident must come from Intercom's 401, not from validation, a wrong path or a missing
    // header: the request reached the stub with the token and the pinned version, and got 401.
    wm.verify(
        1,
        getRequestedFor(urlPathEqualTo("/tickets/642"))
            .withHeader("Authorization", equalTo("Bearer " + TOKEN))
            .withHeader("Intercom-Version", equalTo("2.18")));
    assertThat(wm.getAllServeEvents())
        .singleElement()
        .satisfies(event -> assertThat(event.getResponse().getStatus()).isEqualTo(401));
  }

  /**
   * Matches what every Intercom call must send: the bearer token, a JSON Accept header (Intercom
   * answers 406 without it) and the pinned API version.
   */
  private static MappingBuilder intercom(MappingBuilder request, String token) {
    return request
        .withHeader("Authorization", equalTo("Bearer " + token))
        .withHeader("Accept", equalTo("application/json"))
        .withHeader("Intercom-Version", equalTo("2.18"));
  }

  /** Points the region at WireMock and authenticates with the inline token. */
  private ElementTemplate template(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property("baseUrl", wm.baseUrl())
        .property("authentication.token", TOKEN);
  }

  /**
   * Authenticates with a reusable credential that holds WireMock as its region's host. The task has
   * no region field and sends only the operation path.
   */
  private ElementTemplate credentialTemplate(String operationId) {
    return ElementTemplate.from(ELEMENT_TEMPLATE_PATH)
        .property("operationId", operationId)
        .property(
            "serviceAuthenticationConfiguration",
            "={baseUrl: \"%s\", authentication: {type: \"bearer\", token: \"%s\"}}"
                .formatted(wm.baseUrl(), CREDENTIAL_TOKEN));
  }

  private static BpmnModelInstance singleTask(String taskId) {
    return Bpmn.createProcess().executable().startEvent().serviceTask(taskId).endEvent().done();
  }

  private BpmnModelInstance apply(BpmnModelInstance model, File template, String taskId) {
    return new BpmnFile(model)
        .writeToFile(new File(tempDir, taskId + ".bpmn"))
        .apply(template, taskId, new File(tempDir, taskId + "-applied.bpmn"));
  }

  private ZeebeTest run(BpmnModelInstance model, Map<String, Object> variables) {
    return ZeebeTest.with(camundaClient)
        .deploy(model)
        .createInstance(variables)
        .waitForProcessCompletion();
  }
}
