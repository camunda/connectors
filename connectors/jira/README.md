# Jira Cloud Connector

The Jira Cloud Connector creates, reads, edits and searches Jira issues, comments on them, moves
them through the workflow, assigns them and links them. It has no runtime code: it runs as the
[REST Connector](./../http/rest) (`io.camunda:http-json:1`) with its own element template.

## Supported operations

| Operation | Endpoint | Process use |
|---|---|---|
| Create issue | `POST /rest/api/3/issue` | Open a tracked work item from a process |
| Get issue | `GET /rest/api/3/issue/{issueIdOrKey}` | Branch on the issue status or a field value |
| Edit issue | `PUT /rest/api/3/issue/{issueIdOrKey}` | Update the summary, description, labels or other fields |
| Search issues (JQL) | `POST /rest/api/3/search/jql` | Find issues by project, status or label |
| Add comment | `POST /rest/api/3/issue/{issueIdOrKey}/comment` | Log process steps on the issue |
| Get transitions | `GET /rest/api/3/issue/{issueIdOrKey}/transitions` | Find the transition ID for a target status |
| Transition issue | `POST /rest/api/3/issue/{issueIdOrKey}/transitions` | Move the issue to the next workflow status |
| Assign issue | `PUT /rest/api/3/issue/{issueIdOrKey}/assignee` | Hand the issue to a person |
| Link issues | `POST /rest/api/3/issueLink` | Relate a change to its incident or release |
| Find users | `GET /rest/api/3/user/search` | Turn an email address into an account ID |

### Authentication

Choose a reusable `io.camunda.connectors:jira-authentication:1` credential, or enter the same values
on the task: the site URL, the email address of an Atlassian account and an API token of that
account.

- **Site URL:** `https://<your-site>.atlassian.net`. An API token with scopes only works through
  `https://api.atlassian.com/ex/jira/<cloudId>`, so enter that URL for it. On a task, a
  `camunda.secrets` reference does not work for the site URL. `{{secrets.NAME}}` does.
- **API token:** it expires after at most one year, and then every task fails with `401`. With
  scopes, it needs `read:jira-work`, `write:jira-work` and `read:jira-user`.
- Jira records every change as the user of the token, and that user's permissions apply.

OAuth 2.0 (3LO) is not supported: Atlassian replaces the refresh token with every use, and the
credential holds a fixed value.

### Duplicates and retries

- Create issue, Add comment, Transition issue and Link issues default to 0 retries. Jira has no
  idempotency key, so a repeated request may create a second issue or comment. The other operations
  default to 3.
- Even with 0 retries, the REST Connector's HTTP client sends a request once more after a `429` or
  `503` ([#11342](https://github.com/camunda/connectors/issues/11342)).

### Fields

- **Rich text:** Jira stores descriptions and comments in the
  [Atlassian Document Format](https://developer.atlassian.com/cloud/jira/platform/apis/document/structure/)
  (ADF). The template turns plain text into it, with one paragraph per line. For formatting, use the
  **(ADF)** field, which takes a FEEL context and replaces the plain text. Get issue and Search
  issues return ADF.
- **Empty fields** are left out of the request, so an edit keeps their current values. To clear a
  field, set it to `null` in **Additional fields**, a FEEL context that takes every other field of the
  issue and overrides the named ones.
- **Labels** on Edit issue replace the current ones. To add one, read the issue first and append to
  its list.
- **Issue type, priority and link type** take a name or an ID. A number is sent as the ID.
- **Account IDs:** Jira identifies users by account ID, not by email address. Find users returns it,
  but only if the user of the credential has the global permission *Browse users and groups*.
  Otherwise the list is empty, without an error.
- **Transitions:** the ID depends on the workflow and the current status. This result expression of
  Get transitions finds it: `={doneTransition: response.body.transitions[to.name = "Done"][1].id}`.
  Jira only saves a comment with a transition if the transition has a screen with a comment field.
- **Links:** with the type `Blocks`, the inward issue blocks the outward issue.
- **Search:** results can lag behind changes. Pass the IDs of issues that the process has just
  created in **Issues to reconcile**. For the next page, pass `nextPageToken` of the response. There
  is no total count.
- Edit issue returns the updated issue. Transition issue, Assign issue and Link issues return no
  body.
- A task raises an incident that says why, before any request, when an expression gives an unusable
  value: an empty issue key, account ID, comment, JQL or user query, a transition ID that is not a
  number, an edit without a change, or a list that holds null.

## How the template is built

`element-templates/jira-connector.json` is generated. Never edit it by hand.

1. `src/test/resources/jira-openapi.json` is a trimmed copy of Atlassian's published spec for the
   Jira Cloud platform REST API v3
   (https://developer.atlassian.com/cloud/jira/platform/swagger-v3.v3.json): only the operations
   above and the components they reference, unchanged.
2. `src/test/resources/jira-openapi-overlay.json` is an
   [OpenAPI Overlay](https://spec.openapis.org/overlay/v1.0.0.html) with Camunda's spec changes: it
   sets the operation IDs, which become template property IDs, and removes the authorization code
   flow that the runtime cannot use.
3. `GenerateElementTemplate` runs the OpenAPI generator (`openapi-parser`) on the patched spec, then
   curates the result: operation names, credential, labels and help text, and a request body with
   named fields per operation. `GenerateElementTemplateTest` fails when the committed template is
   stale, or when a refreshed spec no longer has a field.

Regenerate the template after changing the generator or the overlay:

```shell
mvn -pl connectors/jira test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.jira.GenerateElementTemplate \
  -Dexec.classpathScope=test
```

Refresh the pinned spec, then regenerate and review both diffs:

```shell
mvn -pl connectors/jira test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.jira.RefreshOpenApiSpec \
  -Dexec.classpathScope=test
```

To add an operation, add it to `GenerateElementTemplate.OPERATIONS` and to the overlay, refresh the
spec and regenerate.

The end-to-end tests are in
[`connectors-e2e-test-jira`](../../connectors-e2e-test/connectors-e2e-test-jira). They apply the
template and run it against a WireMock stand-in for the Jira API.

The icon is the Jira icon of Atlassian's [`@atlaskit/logo`](https://www.npmjs.com/package/@atlaskit/logo)
package.
