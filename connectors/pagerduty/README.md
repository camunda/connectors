# PagerDuty Connector

The PagerDuty Connector opens, reads, finds and updates PagerDuty incidents, logs notes and status
updates on them, asks for more responders, and finds who is on call. It has no runtime code: it
runs as the [REST Connector](./../http/rest) (`io.camunda:http-json:1`) with its own element
template.

## Supported operations

| Operation | Endpoint | Process use |
|---|---|---|
| Create incident | `POST /incidents` | Open an incident from a process |
| Get incident | `GET /incidents/{id}` | Branch on the incident status |
| List incidents | `GET /incidents` | Find open incidents by service |
| Update incident | `PUT /incidents/{id}` | Acknowledge, resolve or reassign |
| Add incident note | `POST /incidents/{id}/notes` | Log process steps on the incident |
| Post status update | `POST /incidents/{id}/status_updates` | Tell stakeholders about progress |
| Request responders | `POST /incidents/{id}/responder_requests` | Pull in extra responders |
| List on-calls | `GET /oncalls` | Find who is on call |

- Authentication is a PagerDuty REST API key, a
  [general access key or a user token](https://support.pagerduty.com/main/docs/api-access-keys).
  PagerDuty expects `Authorization: Token token=<API_KEY>`, and the REST connector sends an API key
  exactly as entered, so the key field takes the whole value, `Token token=<API_KEY>`. Choose a
  reusable `io.camunda.connectors:pagerduty-authentication:1` credential, or enter the key on the
  task. With a secret that holds only the key, enter `Token token=camunda.secrets.NAME` in the
  credential (Hub resolves a reference after the `=`), or `="Token token=" + camunda.secrets.NAME`
  on the task. The credential rejects a bare `camunda.secrets.NAME`, which would send the key
  without the prefix.
- Accounts in the EU service region use `api.eu.pagerduty.com`. The credential holds the region as
  its base URL, US by default, and the task sends only the operation path as `relativeUrl`. Without
  a credential, the task asks for the region and sends the full `url`.
- Create incident, Update incident, Add incident note and Post status update require a `From`
  header with the email of a valid user on the account. It is not authentication, so it is a task
  field. `GenerateElementTemplateTest` fails when a spec refresh changes which operations need it.
- Every request sends `Accept: application/vnd.pagerduty+json;version=2` and
  `Content-Type: application/json`, which the spec requires.
- Create incident has an **Incident key**. While an incident with the same key is open on the
  service, PagerDuty rejects a second request with it, so a repeated request does not open a
  duplicate.
- List incidents and List on-calls filter by lists (`statuses[]`, `service_ids[]`, `team_ids[]`,
  `schedule_ids[]`, `escalation_policy_ids[]`, `user_ids[]`), which PagerDuty expects as a
  repeated query parameter. The REST connector's query parameter map cannot repeat a parameter, so
  the template appends each list filter to the path once per value. FEEL has no URL encoding
  function, so a chain of `replace` calls percent-encodes `%`, `&`, `+`, `#`, the brackets and
  every character that `URI.create` rejects: the runtime's host validation parses the URL with it.
  The other filters go through the query parameter map, which the REST connector encodes, and are
  always mapped, empty as null, so same-named process variables are not sent.
- List incidents returns only incidents created in the last month unless **Date range** is set to
  **All dates**.
- Empty fields are left out of the request bodies.
- Retries default to 0: creating incidents, notes, status updates and responder requests are not
  idempotent.
- Left out on purpose: sending alerts and change events through the Events API v2
  (`POST /change_events` and `/v2/enqueue`). The Events API is a separate spec and authenticates
  with a per-service routing key in the JSON body, not with the REST API key.

## How the template is built

`element-templates/pagerduty-connector.json` is generated. Never edit it by hand.

1. `src/test/resources/pagerduty-openapi.json` is a trimmed copy of PagerDuty's published spec
   (https://raw.githubusercontent.com/PagerDuty/api-schema/main/reference/REST/openapiv3.json):
   only the operations above and the components they reference, unchanged.
2. `src/test/resources/pagerduty-openapi-overlay.json` is an
   [OpenAPI Overlay](https://spec.openapis.org/overlay/v1.0.0.html) with Camunda's spec changes: it
   removes the `Accept`, `Content-Type` and `From` header parameters, which the template sends as
   hidden headers.
3. `GenerateElementTemplate` runs the OpenAPI generator (`openapi-parser`) on the patched spec, then
   curates the result: operation names, credential and region, headers, labels and help text, and
   named fields with a hidden request body per operation. `GenerateElementTemplateTest` fails when
   the committed template is stale.

Regenerate the template after changing the generator or the overlay:

```shell
mvn -pl connectors/pagerduty test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.pagerduty.GenerateElementTemplate \
  -Dexec.classpathScope=test
```

Refresh the pinned spec, then regenerate and review both diffs:

```shell
mvn -pl connectors/pagerduty test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.pagerduty.RefreshOpenApiSpec \
  -Dexec.classpathScope=test
```

To add an operation, add it to `GenerateElementTemplate.OPERATIONS`, refresh the spec and
regenerate.

The end-to-end tests are in
[`connectors-e2e-test-pagerduty`](../../connectors-e2e-test/connectors-e2e-test-pagerduty). They
apply the template and run it against a WireMock stand-in for the PagerDuty API.
`PagerDutyLiveTests` runs every operation against the live API instead, and is skipped unless
`PAGERDUTY_API_KEY` (the key only), `PAGERDUTY_FROM`, `PAGERDUTY_SERVICE_ID`,
`PAGERDUTY_RESPONDER_POLICY_ID` and optionally `PAGERDUTY_REGION` are set. It opens a low-urgency
incident on that service and resolves it. Its responder request pages everyone on the responder
policy with their high-urgency rules, so use a sandbox policy that pages only you.
