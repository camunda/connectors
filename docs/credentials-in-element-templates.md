# Using Reusable Credentials in Element Templates

This is a practical how-to for adding a reusable-credential (`Configuration`) chooser to a
connector's element template — for humans and agents alike. It complements
[ADR-0004](adr/ADR-0004-configuration-templates-in-element-templates.md), which records *why* the
feature is shaped this way; this document is *how* to build on it correctly, distilled from
migrating REST, GraphQL, Polling, the AWS connector family (~14 connectors + idp-extraction +
aws-sqs), JDBC, Slack, the Microsoft family (Teams, O365 Email inbound, Azure Blob Storage,
and the hand-written O365 Mail and Azure OpenAI templates), and the hand-authored `http-json`
service connectors (Asana, HubSpot, Hugging Face, OpenAI, WhatsApp, EasyPost, Google Maps Platform,
ServiceNow, GitLab, GitHub, Blue Prism, UiPath, Databricks, Camunda Orchestration, Twilio).

If you're adding a credential chooser to a connector that doesn't have one yet, read this end to
end before writing code — most of the mistakes below are easy to make and easy to avoid once you
know they exist.

## The shape: chooser + fallback + effective value

A connector that accepts a reusable credential needs three things, not one:

1. **The chooser** — a `@TemplateProperty(type = Configuration, ...)` field typed as your
   `@Configuration` class. Modeler renders it as a picker. Registering the field alone only emits
   the chooser reference — also add the class to `@ElementTemplate(configurations = {
   YourConfiguration.class })` on the connector class, or the embedded `configurationTemplates`
   entry (and the generator's 8.10-floor check) won't be generated.
2. **The inline fallback** — the connector's existing inline fields, still present for a
   Camunda developer who doesn't want to set up a reusable credential for a one-off call. Hidden
   once a credential is chosen, via a `PropertyCondition.IsEmpty` condition on the chooser field.
3. **An effective-value accessor** — the connector must still read *one* resolved value. Override
   the getter (class-based model) or the record accessor (record-based model) to prefer the bound
   credential and fall back to the inline field. The one exception is a chooser + inline
   **override** field (see "Chooser-only field vs. chooser + inline override" below) — there the
   inline value, when present, is the one meant to take precedence, as `HttpJsonRequest#getUrl()`
   shows below:

   ```java
   // GraphQLRequest (record) — accessor override, not a new synthetic method, so every
   // existing caller of authentication() gets the effective value automatically.
   public Authentication authentication() {
     return authenticationConfiguration != null
         ? authenticationConfiguration.authentication()
         : authentication;
   }
   ```

   ```java
   // JdbcRequest (record) — same pattern for a scalar field.
   public SupportedDatabase database() {
     return configuration != null ? configuration.database() : database;
   }
   ```

   ```java
   // HttpJsonRequest (class) — the getter, not the field, carries the override.
   @Override
   public String getUrl() {
     String inline = super.getUrl();
     return inline != null && !inline.isBlank() ? inline : authenticationConfiguration != null
         ? authenticationConfiguration.url()
         : null;
   }
   ```

   This is the "per-connector merge" approach ADR-0004 resolved on ([Open questions
   (b)](adr/ADR-0004-configuration-templates-in-element-templates.md#open-questions)) — the ETG
   does not merge configuration and inline values for you.

## Field ordering: the chooser must render first

`ConditionPropertyOrderRule` requires a condition's referenced property to appear earlier in the
generated `properties[]` array. The chooser gates the fallback fields, so it must be declared (or
otherwise positioned) before them — this is also the right UX: pick a credential before falling
back to inline fields.

For a flat request this is just declaration order. For a **nested** field — a scalar bound inside
a sub-object rendered elsewhere, like GraphQL's `graphql.url` inside the `graphql` component — the
nested object is emitted as one contiguous block wherever it's declared, so a same-group sibling
declared after it (`urlOverride`, bound to the same underlying input) can end up separated from it
by unrelated fields in the same group once Modeler groups properties by tab. If the two are meant
to occupy the same visual slot, reorder the nested object's own fields so the gated one is last in
its group, and keep any framework-injected properties (e.g. `@DocumentReturnFormat`'s synthetic
fields) off that nested type so nothing trails after it before the sibling renders. Verify by
regenerating and listing the actual `properties[]` order for that group — don't assume from the
Java source alone.

## Chooser-only field vs. chooser + inline override

Not every fallback field needs an "override the credential's value" companion field. Decide based
on whether the property is **independent of the rest of the credential's data**, or **structurally
tied to it**:

- **REST auth's `url`** gets an inline `urlOverride` field, shown once a credential is bound. The
  credential URL is the default endpoint for Basic/Bearer/API-key credentials and may be absent
  for OAuth credentials, which carry their own token endpoint. When the process author supplies an
  inline URL, it takes precedence for every authentication type. This is an explicit trust-model
  decision: choosing the reusable credential and configuring the task destination are both under
  the process author's control, so a reusable credential provides secret storage and reuse rather
  than restricting where that author may send it. The credential and inline URLs remain subject to
  their normal URL and host validation.
- **JDBC's `database` (engine)** gets *no* override once a credential is bound — it's simply
  hidden. The database engine dictates the JDBC driver and URL scheme paired with that specific
  host/port/credentials; overriding just the engine while keeping the credential's connection
  details would produce a connection string for the wrong driver against the wrong server.

Rule of thumb: add an override only when the connector's trust model intentionally lets the process
author choose that value per use, and document which source wins. Keep structurally coupled values
such as JDBC's database engine hidden and immutable once a credential is bound.

## Validation pitfalls

Jakarta Bean Validation and Modeler's client-side constraints don't know about "required only when
visible" — they see one field, and if you leave it wired up naively, one of two ways it fails once
a credential can supply the value:

- **Move requiredness off the raw field, onto the effective value.** `@NotBlank`/`@NotNull` on the
  inline field would reject a legitimately-absent value once a credential supplies it. Replace it
  with an `@AssertTrue` that checks the accessor from the section above, with a message that names
  **both** possible sources:

  ```java
  @AssertTrue(message = "No URL provided by the credential or the element template")
  @JsonIgnore
  public boolean isUrlPresent() {
    return getUrl() != null && !getUrl().isBlank();
  }
  ```

  A bare `"URL is required"` doesn't tell the reader where to provide one — this bit us in exactly
  that form until it was fixed.

- **Keep `constraints.notEmpty = true` on the field explicitly** even after moving Java-side
  requiredness onto the `@AssertTrue` above — dropping `@NotBlank`/`@NotNull` also drops the
  generator-derived `notEmpty` constraint, so add `@PropertyConstraints(notEmpty = true)` back by
  hand. Otherwise Modeler stops requiring the inline field client-side while it's still visible
  (no credential bound), even though the server-side check still catches it.

- **A `@Pattern` regex must accept the empty string if the field is genuinely optional.**
  Jakarta's `@Pattern` treats `null` as valid but *does* run the regex against `""`. Modeler's
  client-side `constraints.pattern` has the same problem — if your pattern is
  `^(https?://).*$`, an empty, optional field fails validation in the properties panel even
  though `notEmpty` correctly says it's not required. Add an empty-string alternative:
  `^($|https?://).*$`.

- **Normalize blank to `null` at the boundary**, not inside validation logic. A hidden field's
  Modeler-emitted value is an empty string, not an absent key — normalize it where the value is
  set (a record's compact constructor, or a class's setter), so every downstream check (pattern,
  presence, effective-value fallback) sees a real `null` instead of having to special-case `""`
  itself:

  ```java
  public void setUrl(final String url) {
    this.url = (url == null || url.isBlank()) ? null : url;
  }
  ```

- **Give a hidden enum/dropdown field a `defaultValue`.** Modeler still writes *some* literal for
  a hidden `zeebe:input` bound to a Dropdown-typed property, even when nothing edits it — an
  unset default risks an empty string reaching an enum deserializer, which throws rather than
  binding to `null`. This doesn't matter functionally once a credential is bound (the accessor
  override ignores the inline value entirely), but it must still be a *parseable* literal.

## Wording the chooser's description

- Say what the user is choosing, not the implementation. `"Choose a reusable credential. When
  set, it is bound as a whole to the connector's 'x' input"` leaks a Java field name that means
  nothing to a low-code user. Prefer: `"Choose a reusable <domain> credential, or configure
  one-time <domain> parameters below."`
- Don't over-claim the protocol. `"REST authentication credential"` is accurate for the REST
  connector itself, but GraphQL and Polling share the same credential type without being
  REST-specific connectors — say `"reusable authentication credential"` for those, and reserve
  the protocol name for the connector it actually names.
- `"Optional. Overrides the URL of the selected credential"` should say **reusable** credential —
  the reader hasn't necessarily internalized that "credential" here always means the reusable
  kind, since the same word could describe the inline fields it's contrasted with.

## Grouping

Don't give a field its own tab just because it existed at the top level before the credential
chooser did. If a field conceptually belongs with the rest of the connection/credential setup —
JDBC's database-engine dropdown, previously its own "Database" group — fold it into that group
(`propertyGroups` on `@ElementTemplate`, and the field's own `group` attribute) rather than
leaving a needless extra tab for one field.

## Versioning

Three separate version numbers are in play; don't conflate them.

- **The connector's element-template `version`.** Bump once per released set of changes, not once
  per internal iteration — see [connector-template-versioning.md](connector-template-versioning.md)
  for the general rule. If you're still iterating within the same unreleased/unmerged PR, land the
  changes at the same version and don't leave behind a `versioned/` snapshot for a version that
  never shipped; regenerate so the archived snapshot is the one true prior *released* state
  (main's), and the live file is the one true next version.
- **The `@Configuration` class's own `version`.** This is independent of the connector's template
  version — it's the credential schema's own floor-semantics revision (see ADR-0004's `Decision`
  section). Bump it when the credential's shape changes in a way that would make an
  already-created instance invalid against the new schema (e.g. adding a new mandatory field) —
  *only* if the prior version was actually released; folding an unreleased iteration into the same
  version applies here too.
- **`engineVersion` must be `^8.10` or newer.** The `Configuration` property type, the chooser,
  and the cluster-variable-backed credential store are an 8.10+ capability — every element
  template using this feature must declare at least `engineVersion = "^8.10"` on its
  `@ElementTemplate`. Check this explicitly when migrating an existing connector: an older
  connector may still be declaring an earlier floor from before it had any reason to bump it.

## Testing checklist

For every property that can come from a credential or an inline field, cover:

- [ ] Credential bound, no inline value — the credential's value is used.
- [ ] No credential, inline value present — the inline value is used.
- [ ] Both present — the credential wins for an inline fallback, while the inline value wins for a
      genuine chooser + inline **override** (see "Chooser-only field vs. chooser + inline override"
      above). Verify precedence through the connector's effective-value accessor, not just through
      `ConnectionHelper`-style resolution helpers if the connector has both.
- [ ] For a genuine inline **override**, cover credentials both with and without their own default
      value. Include a secret-bearing credential and document the trust-model decision that permits
      overriding its default.
- [ ] For a **chooser-only** field that's simply hidden once a credential is bound (JDBC's
      `database` engine), a hidden default doesn't count as "both present" and must be ignored,
      not rejected — `JdbcRequest#database()` intentionally lets the credential win over the
      always-populated `POSTGRESQL` default rather than treating it as a conflict.
- [ ] Neither present, and the credential doesn't (or can't) supply the value — binding fails
      with a message naming both possible sources.
- [ ] The full JSON → Jackson-binding path, not just direct object construction — a
      Modeler-generated diagram can carry unconditional leftover defaults (e.g. a nested
      discriminator's default value) for a field the user never touched, and only the real
      deserialization path exercises that.

Never hand-edit the generated `element-templates/*.json` (or the embedded `configurationTemplates`
block) to test these — regenerate via the connector's `GenerateElementTemplate` test class or a
module build (`mvn test-compile`), then diff. The generator embeds serialization details (enum
casing, an `elementTemplateVersion` display value mirroring the numeric version, per-group
property ordering) that are easy to get subtly wrong by hand and won't be caught by an eyeball
review of the JSON.

This rule assumes a generator exists. The O365 Mail and Azure OpenAI templates
(`connectors/microsoft/mail/` and `connectors/microsoft/azure-open-ai/`) are the exception: they
have no `src/`, no connector class, and no `GenerateElementTemplate` to run, so their JSON is
hand-maintained source and hand-editing it is simply how you change it. Each embeds a verbatim
copy of the `io.camunda.connectors:rest-authentication:1` schema, taken from
`connectors/http/rest/element-templates/http-json-connector.json`, as its `configurationTemplates`
block. Unlike every other consumer of that credential, these two cannot regenerate the copy from
`RestAuthenticationConfiguration.java` — whoever changes that class, or any of the nested
authentication model classes it embeds (e.g. `ApiKeyAuthentication`, `BasicAuthentication`,
`BearerAuthentication`, `OAuthAuthentication`, `OAuthRefreshTokenAuthentication`), must re-copy the
embedded `configurationTemplates` block into both templates by hand, since nothing else keeps them
in sync.

Salesforce (`connectors/salesforce/`) sits in between: it also has no `src/main` and runs as
`io.camunda:http-json:1`, but its template is derived from HTTP JSON's generated one by
`GenerateElementTemplate` (a test-scope class, run manually). Instead of reusing HTTP JSON's
`rest-authentication` credential type, it embeds its own `io.camunda.connectors:salesforce-authentication:1`,
derived from that one and narrowed to the bearer and OAuth 2.0 client-credentials types Salesforce
supports, so the chooser offers only Salesforce credentials. Two consequences:

- The runtime binds the credential as `RestAuthenticationConfiguration`, which never checks the
  credential type's id, so its rules still apply — e.g. a bearer credential must carry a URL, which
  the Salesforce credential labels as the instance URL.
- No `@Configuration` class or `ConfigurationValidator` exists for the Salesforce id, so
  configuration validation reports it as unsupported.

A change to `RestAuthenticationConfiguration` makes Salesforce's `GenerateElementTemplateTest` fail
as stale — rerun the generator and commit the result. If the committed Salesforce template version
has already been released, that's a non-cosmetic change to it: bump `TEMPLATE_VERSION` and archive
the previous version under `versioned/` first, and bump `SALESFORCE_CREDENTIAL_VERSION` too if the
change would invalidate existing Salesforce credentials.

The hand-authored `http-json` service connectors (`connectors/asana/`, `hubspot/`, `hugging-face/`,
`openai/`, `whatsapp/`, `easy-post/` and `google-maps-platform/`) are hand-maintained like O365
Mail, but each writes its own credential type, `io.camunda.connectors:<name>-authentication:1`,
directly into its template's `configurationTemplates` instead of copying `rest-authentication`.
There is no Java per connector. Instead:

- The chooser binds to `serviceAuthenticationConfiguration`, not `authenticationConfiguration`.
  `HttpJsonRequest` reads it as `ServiceAuthenticationConfiguration`: an `authentication` object,
  an optional `baseUrl` and optional `parameters`. It never requires a URL, because these
  templates fix their own endpoint. Every credential type saves into that one record.
- One credential type per connector, never a shared one: the credential picker is filtered by the
  credential type's id only, so a shared type would offer every connector's credentials to every
  other connector. The three ServiceNow templates are one service and share one type.
- The credential type fixes the authentication mechanism with hidden constants:
  `authentication.type = bearer` for the token-based services;
  `authentication.type = basic` and `authentication.password = SPEC_PASSWORD_EMPTY_PATTERN` for EasyPost;
  `authentication.type = apiKey`, `authentication.apiKeyLocation = query` and
  `authentication.name = key` for Google Maps. Hub saves hidden defaults with the credential.
- When the address is something only the admin knows (a ServiceNow instance, a Databricks host, a
  Camunda cluster), the credential holds it and the template sends only the rest of the URL:
  - The template keeps its absolute `url` property for the no-credential case, gated with
    `isEmpty: true` on the chooser, and adds a twin bound to `relativeUrl` with the base part
    removed, gated with `isEmpty: false`. `HttpJsonRequest#getUrl()` concatenates the credential's
    `baseUrl` and the `relativeUrl`, so the `relativeUrl` must start with `/`. Trailing slashes of the
    `baseUrl` are removed, so an admin-entered base URL can end with one. An inline `url` is ignored when the credential
    has a `baseUrl` and the task sends a `relativeUrl`.
  - The admin enters only what cannot be known. The credential type holds the rest as hidden
    constants that refer to the entered values with `${name}` placeholders, for example
    `baseUrl = https://${instance}.service-now.com` next to a visible `parameters.instance`, or
    `authentication.username = ${accountSid}` for Twilio. `ServiceAuthenticationConfiguration`
    replaces the placeholders in `baseUrl`, the OAuth token endpoint and the Basic username, and
    nowhere else. Secrets are never expanded.
  - A credential may offer a variant dropdown inside one credential type (Bearer or OAuth,
    SaaS or Self-Managed). The variant-specific fields and hidden constants are conditioned on
    the dropdown's property id. Credentials with two properties that save into the same binding
    (a visible one and a hidden one) need distinct ids.
  - Inline values a credential replaces, including hidden constants such as `authentication.type`,
    must all be gated: a leftover partial `authentication` object would fail validation.
- GitHub's credential holds a personal access token only. GitHub App authentication stays on the
  task: its installation token is minted by an intrinsic function that the runtime allows only
  where the process definition declares it, so supporting it from a credential would need a hidden
  FEEL deref of the credential's fields, which ADR-0004 removed.
- The template `engines` must be `^8.11` or newer: an older runtime ignores the new input and
  sends no authentication.
- Map every input the runtime reads by name, or a process variable of that name fills it. Zeebe
  resolves an input the template does not map from the process instance, so a variable called `url`
  would redirect a credential-bound request and send the credential's token there:
  - The chooser is not `optional`. An empty chooser is then mapped without a source, which Zeebe
    evaluates to null. An optional one is not mapped when empty.
  - A hidden `authenticationConfiguration` input with the value `=null`, without a condition. That
    is the REST connector's own credential input. The runtime prefers the service credential, but the
    mapping keeps a process variable of that name out of the request altogether.
  - When the template sends `relativeUrl`, also a hidden `url` input with the value `=null` and the
    condition `isEmpty: false` on the chooser, next to the `relativeUrl` twins.

  `TemplateUnmappedInputsTest` checks all three for every template with a chooser.
- `HttpJsonRequest#serviceAuthenticationConfiguration` is `@TemplateProperty(ignore = true,
  type = Hidden)`. The explicit type is what makes the generator treat the field as a leaf so
  `ignore` applies; without it the generator expands the record into the REST template.
- Changes to `RestAuthenticationConfiguration` do not affect these templates.

## Trying it out locally

A reusable credential is just a cluster variable with a `metadata` bag, so you can create one
against a local running cluster without Hub or a Modeler UI:

```bash
# "value" holds the @Configuration class's fields verbatim, e.g. authentication + url.
# configurationTemplateVersion must match that class's own @Configuration.version() — not
# necessarily 1 — or the instance will be older than the chooser's floor and rejected.
curl -X POST http://localhost:8080/v2/cluster-variables/global \
  -H 'Content-Type: application/json' \
  -d '{
    "name": "myCredential",
    "metadata": {
      "kind": "CREDENTIAL",
      "configurationTemplate": "<the @Configuration id, e.g. io.camunda.connectors:rest-authentication:1>",
      "configurationTemplateVersion": "<the @Configuration class's version(), e.g. 1>",
      "displayName": "My Credential (demo)"
    },
    "value": { "authentication": { "type": "bearer", "token": "..." }, "url": "https://example.com" }
  }'
```

Reference it from a BPMN model with `=camunda.vars.env.myCredential` on the chooser's bound input.
The engine stores and returns the value verbatim — nothing credential-specific is engine-side, so
this works today even where Hub/Modeler's own chooser UI for a given template isn't wired up yet.

## See also

- [ADR-0004: Configuration Templates in Element Templates](adr/ADR-0004-configuration-templates-in-element-templates.md)
  — the design decision this guide builds on.
- [connector-template-versioning.md](connector-template-versioning.md) — the general
  element-template versioning rules referenced above.
- `AGENTS.md` → Connector implementation patterns — points here.
