# PagerDuty Connector

The PagerDuty Connector opens, reads, finds and updates PagerDuty incidents, logs notes and status
updates on them, asks for more responders, and finds who is on call. It calls the PagerDuty REST
API v2 as `io.camunda:pagerduty:1`.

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

## Authentication

A PagerDuty REST API key, a
[general access key or a user token](https://support.pagerduty.com/main/docs/api-access-keys), and
the account's service region, US or EU. Choose a reusable
`io.camunda.connectors:pagerduty-api-key:1` credential, or enter the key and region on the task.
Enter the key only: the connector sends `Authorization: Token token=<key>`, and drops a
`Token token=` prefix if one was entered. In a credential, a secret is `camunda.secrets.NAME`; on
the task, `=camunda.secrets.NAME`.

`PagerDutyConfigurationValidator` checks a stored credential with `GET /abilities`, which every
valid key may call, on the credential's region.

## Behaviour

- Every request sends `Accept: application/vnd.pagerduty+json;version=2`, and requests with a body
  `Content-Type: application/json`.
- Create incident, Update incident, Add incident note and Post status update send the `From`
  header that PagerDuty requires: the email of a user on the account.
- Empty fields are left out of the request bodies and query strings.
- The connector builds and percent-encodes the whole URL. List filters repeat once per value, such
  as `statuses[]=triggered&statuses[]=acknowledged`. A `null` in a list is sent empty, such as
  `schedule_ids[]=`, which List on-calls reads as on-calls outside any schedule. Incident IDs are
  encoded as one path segment, dots included, and may be incident numbers.
- List incidents returns only incidents created in the last month unless **Date range** is set to
  **All dates**.
- The result is PagerDuty's JSON response, such as `{incident: {...}}` or
  `{incidents: [...], more: false}`.
- A failed call raises an error with the HTTP status as its code, such as `404`, PagerDuty's error
  message, and the response in `error.variables.response`.
- Notes, status updates, responder requests and incidents without an **Incident key** are not
  retried after a 5xx, a 408 or a lost connection, because PagerDuty may have applied them. The job
  fails with an incident instead. Set an **Incident key** on Create incident to allow retries: while
  an incident with the same key is open on the service, PagerDuty rejects a second one.
- Left out on purpose: the Events API v2 (`/v2/enqueue`, `/v2/change/enqueue`). It authenticates
  with a per-service routing key, not the REST API key.

## Element template

`element-templates/pagerduty-outbound-connector.json` and its hybrid variant are generated from
the annotations on `PagerDutyFunction` and the model classes by
`element-template-generator-maven-plugin` during the build. Never edit them by hand.

## Tests

- `PagerDutyFunctionTest` and `PagerDutyConfigurationValidatorTest` run the connector against
  WireMock through the real HTTP client.
- [`connectors-e2e-test-pagerduty`](../../connectors-e2e-test/connectors-e2e-test-pagerduty)
  applies the element template to service tasks and runs them on a Zeebe engine against WireMock.
