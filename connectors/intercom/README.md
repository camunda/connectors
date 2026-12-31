# Intercom Connector

The Intercom Connector manages Intercom contacts, conversations, messages and tickets from a
process. It has no runtime code: it runs as the [REST Connector](./../http/rest)
(`io.camunda:http-json:1`) with its own element template.

## Supported operations

| Operation | Endpoint | Process use |
|---|---|---|
| Create contact | `POST /contacts` | Register a new customer or lead |
| Search contacts | `POST /contacts/search` | Find a contact by email or external ID |
| Update contact | `PUT /contacts/{contact_id}` | Sync onboarding status into contact attributes |
| Add contact note | `POST /contacts/{contact_id}/notes` | Record a process outcome on the customer |
| Send message | `POST /messages` | Notify a customer in-app or by email |
| Get conversation | `GET /conversations/{conversation_id}` | Read a conversation for routing or AI triage |
| Search conversations | `POST /conversations/search` | Find open conversations by contact or state |
| Reply to conversation | `POST /conversations/{conversation_id}/reply` | Answer the customer or add an internal note |
| Manage conversation | `POST /conversations/{conversation_id}/parts` | Route to an admin or team, or close, snooze or open |
| Create ticket | `POST /tickets` | Open a tracked case for back-office work |
| Get ticket | `GET /tickets/{ticket_id}` | Check the ticket state to branch |
| Update ticket | `PUT /tickets/{ticket_id}` | Set the state, assignee or attributes |

- Authentication is the access token of an Intercom app, sent as a bearer token. Choose a reusable
  `io.camunda.connectors:intercom-authentication:1` credential, which holds the token and the
  region, or enter both on the task.
- Intercom hosts workspaces in three regions: US (`api.intercom.io`), Europe
  (`api.eu.intercom.io`) and Australia (`api.au.intercom.io`). The region dropdown saves the
  region's host as the credential's base URL, and the task sends only the operation path as
  `relativeUrl`. Without a credential, the task has the same region dropdown and sends the full
  `url`.
- Every request sends `Accept: application/json`: Intercom answers `406 Not Acceptable` without
  it.
- Every request sends `Intercom-Version: 2.18`, the version of the spec the template is generated
  from. Without the header, Intercom uses the version set on the app. `GenerateElementTemplateTest`
  fails when a spec refresh brings a newer version.
- Create contact: a user needs an email or an external ID, a lead needs neither. External ID is
  shown for users only: Intercom ignores it for a lead without an error and assigns its own. If a
  user with the same email or external ID exists, Intercom answers `409` and the error message
  holds that contact's ID: catch it with an error expression, or call Search contacts first.
- Update contact: Intercom accepts an email that another user already has, so two users can share
  it, and it ignores an external ID for a lead without an error. The task does not know whether
  the contact is a lead, so the field stays visible with a note.
- Search contacts: Intercom's search index can lag by a few minutes. Exact matches (`=`) on
  `email`, `external_id` or `id` find a new contact at once; other searches may miss it until the
  index catches up.
- Path IDs are joined as strings, so an ID held as a number, such as an all-digit conversation ID,
  keeps the URL. Snooze until takes Unix seconds; its tooltip shows the FEEL for one day from now.
- Ticket attributes: a list attribute takes the label or the ID of an option. Intercom ignores a
  value that matches neither, without an error, and `null` clears an attribute.
- Update ticket sends the admin ID as a number, because Intercom rejects it as a string there. A
  value that is not a number is sent as it is, so Intercom rejects it. Setting the state a ticket
  already has fails with `400 Cannot transition ticket to the same state`.
- Results per page and Snooze until are number fields. A FEEL expression that gives a non-number
  is sent as it is, so Intercom rejects it instead of the value being dropped.
- The admin who sends a message, replies, or assigns or closes a conversation is a task field, not
  part of the credential.
- Search contacts and Search conversations take the query as a FEEL context with `field`,
  `operator` and `value`, or a list of filters joined with `AND` or `OR`.
- Send message by email needs a production workspace. Intercom developer workspaces cannot send
  email: Intercom answers `400 This email was not sent`, whatever the recipient.
- Send message has no recipient role: Intercom finds the contact by ID, a user or a lead, and the
  template always sends `to.type: "user"`, which the spec requires.
- Send message supports in-app messages and emails. WhatsApp messages are not offered: they need a
  WhatsApp template and its components.
- Replies are written as an admin. Replies on behalf of a contact are not offered.
- Manage conversation is one operation with an **Action** dropdown: Assign, Close,
  Snooze or Open. Assign takes the ID of an admin or a team, and Intercom tells which from the ID,
  so the template always sends `type: "admin"`. Assigning a team removes the assigned admin;
  assigning an admin keeps the team; `0` unassigns both.
- Get conversation can return the messages as plain text, for example to pass them to an AI agent.
  It returns the 500 most recent conversation parts: the template sends no `page`, and without it
  Intercom leaves older parts out.
- Search contacts has a **Names and emails** dropdown (`escape_identity`). **As stored**, the
  default, returns names and emails exactly as saved, so they can be sent back unchanged.
  **HTML-escaped**, Intercom's own default, returns `&` as `&amp;`, ready for an HTML message body.
  Create contact, Update contact and Get ticket always return them escaped: the spec documents no
  way to turn that off for them, and an escaped value sent back is stored as text. To read one
  contact, search by `id` or `external_id`.
- The other query parameters of the spec are not offered.
- Empty fields are left out of the request. Fields that a dropdown hides, such as the subject of an
  in-app message, are never sent, even when a process variable has the same name.
- Retries default to 0: creating contacts and tickets, sending messages, replying and adding notes
  are not idempotent.

## How the template is built

`element-templates/intercom-connector.json` is generated. Never edit it by hand.

1. `src/test/resources/intercom-openapi.json` is a trimmed copy of Intercom's published spec for
   API version 2.18
   (https://raw.githubusercontent.com/intercom/Intercom-OpenAPI/main/descriptions/2.18/api.intercom.io.yaml):
   only the operations above and the components they reference, unchanged, as JSON.
2. `src/test/resources/intercom-openapi-overlay.json` is an
   [OpenAPI Overlay](https://spec.openapis.org/overlay/v1.0.0.html) with Camunda's spec changes: it
   removes the Intercom-Version header parameter, which the template sends as a hidden constant.
3. `GenerateElementTemplate` runs the OpenAPI generator (`openapi-parser`) on the patched spec, then
   curates the result: operation names, credential and region, fixed headers, labels and help text,
   and a request body with named fields per operation. `GenerateElementTemplateTest` fails when the
   committed template is stale.

Regenerate the template after changing the generator or the overlay:

```shell
mvn -pl connectors/intercom test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.intercom.GenerateElementTemplate \
  -Dexec.classpathScope=test
```

Refresh the pinned spec, then regenerate and review both diffs:

```shell
mvn -pl connectors/intercom test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.intercom.RefreshOpenApiSpec \
  -Dexec.classpathScope=test
```

To add an operation, add it to `GenerateElementTemplate.OPERATIONS`, refresh the spec and
regenerate.

The end-to-end tests are in
[`connectors-e2e-test-intercom`](../../connectors-e2e-test/connectors-e2e-test-intercom). They apply
the template and run it against a WireMock stand-in for the Intercom API.
