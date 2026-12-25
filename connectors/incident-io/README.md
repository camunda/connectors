# incident.io Connector

The incident.io Connector declares, updates and finds incident.io incidents, pages on-call
responders and records follow-ups. It has no runtime code: it runs as the
[REST Connector](./../http/rest) (`io.camunda:http-json:1`) with its own element template.

## Supported operations

| Operation | Endpoint | Process use |
|---|---|---|
| Create incident | `POST /v2/incidents` | Declare an incident from a process |
| Get incident | `GET /v2/incidents/{id}` | Branch on status or severity |
| List incidents | `GET /v2/incidents` | Find open incidents by status, severity or date |
| Update incident | `POST /v2/incidents/{id}/actions/edit` | Change the name, summary, severity, status or custom fields |
| Post incident update | `POST /v2/incident_updates` | Share progress, optionally with a new status or severity |
| Attach external resource | `POST /v1/incident_attachments` | Link a ticket, pull request or URL to the incident |
| Create escalation | `POST /v3/escalations` | Page on-call responders |
| Get escalation | `GET /v3/escalations/{id}` | Check whether the page was acknowledged |
| Create follow-up | `POST /v3/follow_ups` | Record work to do after the incident |
| Find users | `GET /v2/users` | Turn an email address into a user ID |
| List severities | `GET /v1/severities` | Turn a severity name into its ID |
| List incident statuses | `GET /v1/incident_statuses` | Turn a status name into its ID |

- Authentication is an incident.io
  [API key](https://app.incident.io/settings/api-keys), sent as a bearer token. Choose a reusable
  `io.camunda.connectors:incident-io-authentication:1` credential, or enter the key on the task.
- Each API key has its own permissions, chosen when it is created. Update incident needs
  `incidents.view` plus one scope per property it changes, for example `incidents.update_severity`.
- Create incident, Post incident update and Create escalation need an idempotency key, which
  incident.io uses to drop duplicates. Build it from a business key that stays the same across
  retries. The field only takes a FEEL expression, because a constant key would make every process
  instance after the first a duplicate.
- Attach external resource and Create follow-up have no idempotency key, so a repeated request may
  create a duplicate. Their retries default to 0. The REST Connector's HTTP client still sends a
  request once more after a `429` or `503`
  ([#11342](https://github.com/camunda/connectors/issues/11342)). The other operations default to 3
  retries.
- A task raises an incident that says why, before any request, when an expression gives an unusable
  value that would widen the request: Find users without an email address, an incident or escalation ID that is empty or holds
  characters such as `/`, and a List incidents filter whose list is empty or holds null. A filter
  that is null as a whole counts as empty and is not sent.
- Update incident only changes the fields that are set. Empty fields are left out of every request.
- List incidents returns up to 250 incidents per page, the newest first, without test and tutorial
  incidents. A filter repeats once per value and has an operator in its name, such as
  `status[one_of]=<id>`. The REST Connector's query parameter map cannot repeat a parameter, so the
  template builds the query string in the path. FEEL has no URL encoding function, so a chain of
  `replace` calls percent-encodes `%`, `&`, `+`, `#`, the brackets and every character that
  `URI.create` rejects: the runtime's host validation parses the URL with it.
- incident.io limits the default API key to 1200 requests per minute, and List incidents and Create
  escalation to 60. An API key can create 10 incidents per hour where a Slack or Microsoft Teams
  channel is created, and 300 per hour otherwise.

## How the template is built

`element-templates/incident-io-connector.json` is generated. Never edit it by hand.

1. `src/test/resources/incident-io-openapi.json` is a trimmed copy of incident.io's published spec
   (https://api.incident.io/v1/openapiV3.json): only the operations above and the components they
   reference, unchanged.
2. `src/test/resources/incident-io-openapi-overlay.json` is an
   [OpenAPI Overlay](https://spec.openapis.org/overlay/v1.0.0.html) with Camunda's spec changes: it
   replaces operation IDs such as `Incidents V2#Create` with `create-incident`, because they become
   template property IDs.
3. `GenerateElementTemplate` runs the OpenAPI generator (`openapi-parser`) on the patched spec, then
   curates the result: operation names, credential, fixed base URL, labels and help text, and a
   request body with named fields per operation. `GenerateElementTemplateTest` fails when the
   committed template is stale, or when a refreshed spec no longer has a field or dropdown value.

Regenerate the template after changing the generator or the overlay:

```shell
mvn -pl connectors/incident-io test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.incidentio.GenerateElementTemplate \
  -Dexec.classpathScope=test
```

Refresh the pinned spec, then regenerate and review both diffs:

```shell
mvn -pl connectors/incident-io test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.incidentio.RefreshOpenApiSpec \
  -Dexec.classpathScope=test
```

To add an operation, add it to `GenerateElementTemplate.OPERATIONS` and to the overlay, refresh the
spec and regenerate.

The end-to-end tests are in
[`connectors-e2e-test-incident-io`](../../connectors-e2e-test/connectors-e2e-test-incident-io). They
apply the template and run it against a WireMock stand-in for the incident.io API.
