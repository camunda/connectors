# Zendesk Support Connector

The Zendesk Support Connector creates, updates and finds Zendesk tickets, and keeps users and
organizations in step with your own records. It has no runtime code: it runs as the
[REST Connector](./../http/rest) (`io.camunda:http-json:1`) with its own element template.

## Supported operations

| Operation | Endpoint | Process use |
|---|---|---|
| Create ticket | `POST /api/v2/tickets` | Open a support case from a process |
| Get ticket | `GET /api/v2/tickets/{ticket_id}` | Branch on the ticket status |
| Update ticket | `PUT /api/v2/tickets/{ticket_id}` | Change status or assignee, add a public reply or an internal note |
| List ticket comments | `GET /api/v2/tickets/{ticket_id}/comments` | Read the conversation for review or AI triage |
| Search | `GET /api/v2/search` | Find tickets, users or organizations by a business key |
| Create or update user | `POST /api/v2/users/create_or_update` | Sync a customer from a CRM or onboarding process |
| Search users | `GET /api/v2/users/search` | Find a user by email address, name or external ID |
| Create or update organization | `POST /api/v2/organizations/create_or_update` | Sync a customer account |

### Authentication

Choose a reusable `io.camunda.connectors:zendesk-authentication:1` credential, or enter the same
values on the task: the subdomain of your Zendesk account, and one of these.

- **OAuth client credentials** (default): the identifier and secret of a confidential OAuth client
  from Zendesk Admin Center. Requests act as the user the client belongs to, and fail once that user
  is deleted or loses permissions. The runtime gets an access token from
  `https://<subdomain>.zendesk.com/oauth/tokens` with the scopes of the credential. The default
  scopes cover every operation. Search needs `read`, which gives read access to all of Zendesk:
  remove it if you do not use that operation.
- **API token**: the email address of a Zendesk user and an API token, sent as basic authentication.
  The template adds the `/token` suffix that Zendesk expects after the address. Zendesk has
  deprecated API tokens and plans to remove them on April 30, 2027.

Access tokens from the authorization code flow are not supported: they expire, and the refresh token
changes with every use.

### Duplicates and retries

- Create ticket and Update ticket default to 0 retries, because a repeated request may create a
  second ticket or comment. The other operations default to 3.
- Create ticket takes an optional idempotency key. For two hours, Zendesk answers a request with a
  known key and the same content with the existing ticket, and one with other content with `400`. Use
  a new value for each new ticket, also in each iteration of a loop, and the same value only for
  retries of that ticket. With a key, you can raise the retries.
- Even with 0 retries, the REST Connector's HTTP client sends a request once more after a `429` or
  `503` ([#11342](https://github.com/camunda/connectors/issues/11342)), and Update ticket, a `PUT`,
  also after a lost connection. An idempotency key covers this for Create ticket. Update ticket has
  no such key: a comment could be added twice.
- Create or update user needs an email address or an external ID, and Create or update organization
  an external ID or an organization ID. Zendesk matches existing records on them, so a repeated
  request creates no duplicate.

### Fields

- Empty fields are left out of the request, so an update keeps their current values. To clear a
  field, set it to `null` in **Additional fields**, a FEEL context that takes every other field of the
  Zendesk object and overrides the named ones.
- Notes on Create or update organization are an exception: if the Zendesk user of the credential may
  not edit organizations, Zendesk can clear the notes of an existing organization when the field is
  empty. Use a user who may edit organizations.
- Tags and domain names replace the current ones. An empty list removes them all.
- **Prevent overwriting** on Update ticket sends `safe_update` with the last known `updated_at`.
  Zendesk answers `409` if somebody has changed the ticket since. Handle it with an error expression.
- A task raises an incident that says why, before any request, when an expression gives an unusable
  value: a ticket ID that is not a number, a search without a query, an empty comment or requester,
  another ID that is not a number, or a list that holds null.
- List ticket comments always uses Zendesk's cursor pagination. Search and Search users only have
  offset pagination, with at most 1,000 and 10,000 results per query.
- Accounts with brand separation can require a brand for user searches. Set **Brand ID** on Search
  users to `all`, `0` or the ID of a brand if Zendesk answers `400` without it.
- New and changed records can take a few minutes to appear in Search. Use Get ticket to read a ticket
  that the process has just created.

## How the template is built

`element-templates/zendesk-connector.json` is generated. Never edit it by hand.

1. `src/test/resources/zendesk-openapi.json` is a trimmed copy of Zendesk's published spec for the
   Support API (https://developer.zendesk.com/zendesk/oas.yaml), converted to JSON: only the
   operations above and the components they reference, unchanged.
2. `src/test/resources/zendesk-openapi-overlay.json` is an
   [OpenAPI Overlay](https://spec.openapis.org/overlay/v1.0.0.html) with Camunda's spec changes: it
   sets the operation IDs, which become template property IDs, removes the authorization code flow
   that the runtime cannot use, and adds two things that Zendesk documents outside the spec: the
   `Idempotency-Key` header and the pagination of the search.
3. `GenerateElementTemplate` runs the OpenAPI generator (`openapi-parser`) on the patched spec, then
   curates the result: operation names, credential, labels and help text, and a request body with
   named fields per operation. `GenerateElementTemplateTest` fails when the committed template is
   stale, or when a refreshed spec no longer has a field.

Regenerate the template after changing the generator or the overlay:

```shell
mvn -pl connectors/zendesk test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.zendesk.GenerateElementTemplate \
  -Dexec.classpathScope=test
```

Refresh the pinned spec, then regenerate and review both diffs:

```shell
mvn -pl connectors/zendesk test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.zendesk.RefreshOpenApiSpec \
  -Dexec.classpathScope=test
```

To add an operation, add it to `GenerateElementTemplate.OPERATIONS` and to the overlay, refresh the
spec and regenerate.

The end-to-end tests are in
[`connectors-e2e-test-zendesk`](../../connectors-e2e-test/connectors-e2e-test-zendesk). They apply
the template and run it against a WireMock stand-in for the Zendesk API.
