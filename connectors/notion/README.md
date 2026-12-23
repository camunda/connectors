# Notion Connector

The Notion Connector creates, updates, finds and reads Notion pages and database items, and adds
content and comments to pages. It has no runtime code: it runs as the
[REST Connector](./../http/rest) (`io.camunda:http-json:1`) with its own element template.

## Supported operations

| Operation | Endpoint | Process use |
|---|---|---|
| Create page | `POST /v1/pages` | Add a database item or a document |
| Get page | `GET /v1/pages/{page_id}` | Read page properties to branch |
| Update page | `PATCH /v1/pages/{page_id}` | Set a status or other properties |
| Query data source | `POST /v1/data_sources/{data_source_id}/query` | Find database items by filter |
| Search by title | `POST /v1/search` | Locate a page or database by title |
| Get page as Markdown | `GET /v1/pages/{page_id}/markdown` | Feed page content to an AI agent |
| Append content | `PATCH /v1/pages/{page_id}/markdown` | Add notes or results to a page |
| Add comment | `POST /v1/comments` | Leave a review or approval note |

- Authentication is a Notion access token, sent as a bearer token: a
  [personal access token](https://developers.notion.com/guides/connections-and-tokens/personal-access-tokens),
  which acts as the user who created it, or the token of an
  [internal connection](https://developers.notion.com/guides/authorization/overview). Choose a
  reusable `io.camunda.connectors:notion-authentication:1` credential, or enter the token on the
  task.
- An internal connection only sees the pages and databases that are shared with it. For pages the
  token cannot access, Notion answers `404`, and the job fails.
- Every request sends `Notion-Version: 2026-12-01`, the latest version in the spec.
  `GenerateElementTemplateTest` fails when a spec refresh brings a newer one.
- On this version, Query data source and Search return only each page's title unless the request
  lists the properties to return. Both operations have a **Properties to return** field, a FEEL
  list of property names or IDs. The REST connector's query parameter map cannot repeat a
  parameter, so the template appends `filter_properties` once per property to the path. FEEL has no
  URL encoding function, so a chain of `replace` calls percent-encodes `%`, `&`, `+`, `#` and every
  character that `URI.create` rejects: the runtime's host validation parses the URL with it. Get
  page always returns every property.
- Property IDs work as Notion returns them, already URL-encoded (`F%7D%7Bp`). The template encodes
  the `%` again, and Notion matches the ID either way (checked live on Query data source and
  Search).
- Databases are queried through a data source ID, not a database ID. Copy it in Notion from the
  database settings under **Manage data sources**, or find it with **Search by title**.
- Page properties, filters and sorts are FEEL contexts in Notion's JSON format. Empty fields are
  left out of the request.
- Markdown is Notion-flavored Markdown, the default on `2026-12-01`. Append content inserts the
  Markdown at the end of the page. Its response holds the whole page as Markdown, so keep only
  what the process needs with a result expression.
- Retries default to 0: creating pages, appending content and adding comments are not idempotent.

## How the template is built

`element-templates/notion-connector.json` is generated. Never edit it by hand.

1. `src/test/resources/notion-openapi.json` is a trimmed copy of Notion's published spec
   (https://developers.notion.com/openapi.json): only the operations above and the components they
   reference, unchanged.
2. `src/test/resources/notion-openapi-overlay.json` is an
   [OpenAPI Overlay](https://spec.openapis.org/overlay/v1.0.0.html) with Camunda's spec changes: it
   removes the Notion-Version header parameter, which the template sends as a hidden constant. The
   spec's basic scheme is only used by the OAuth token operations, so trimming already leaves it
   out.
3. `GenerateElementTemplate` runs the OpenAPI generator (`openapi-parser`) on the patched spec, then
   curates the result: operation names, credential, fixed base URL and headers, labels and help
   text, and a request body with named fields per operation. `GenerateElementTemplateTest` fails
   when the committed template is stale.

Regenerate the template after changing the generator or the overlay:

```shell
mvn -pl connectors/notion test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.notion.GenerateElementTemplate \
  -Dexec.classpathScope=test
```

Refresh the pinned spec, then regenerate and review both diffs:

```shell
mvn -pl connectors/notion test-compile exec:java \
  -Dexec.mainClass=io.camunda.connector.notion.RefreshOpenApiSpec \
  -Dexec.classpathScope=test
```

To add an operation, add it to `GenerateElementTemplate.OPERATIONS`, refresh the spec and
regenerate.

The end-to-end tests are in
[`connectors-e2e-test-notion`](../../connectors-e2e-test/connectors-e2e-test-notion). They apply the
template and run it against a WireMock stand-in for the Notion API.
