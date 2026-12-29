# Element templates

This page covers how the element templates are generated and the rules for template text.

The element templates are generated from `BedrockCodeInterpreterConnectorFunction` and its data model. Never edit the
JSON by hand: not the files in `element-templates/`, not `hybrid/`, and never `versioned/`, which holds the released
snapshots. Edit the `@ElementTemplate` and `@TemplateProperty` annotations and regenerate:

```bash
./mvnw -pl connectors/aws/aws-bedrock-codeinterpreter -am -DskipTests process-classes   # git status must show no template diff
```

- The behavior of the template versions 1 to 3 stays as released. A new field is optional. It has no default, or a
  default that keeps the current behavior.
- A new template version follows the repo-root conventions, and the archived snapshot goes to `versioned/`.
- The connector function stays registered in `META-INF/services`.
- The repo-root [`AGENTS.md`](../../../../AGENTS.md#element-templates) lists the checks that CI runs on templates.

## Template text

Template text is for process developers, often low-code, and for coding agents. English is often not their first
language. A process developer can configure the template without opening the documentation.

- Put a fact in the template only if the process developer needs it to set a correct value. Put the rest in the
  documentation and link to it.
- `tooltip`: explanations and links, at most 200 characters of prose before the link. `placeholder`: the default
  value or an example, without a trailing period, for text inputs only. `description`: a value constraint or a
  `Note:` or `Warning:` marker, one short sentence of at most 100 visible characters. `label`: a short noun phrase
  under about 30 characters, without a trailing period.
- Use the active voice and the present tense, and address the user directly: "Specify the session timeout."
- No Latin abbreviations. Write "for example" and "that is".
- End each `tooltip` and `description` with a period. Use `<br>` and not `<br/>`.
- Use the term of docs.camunda.io for a concept. Documentation links pin the current released minor and are never
  unversioned or `/next/`. Name the target in the link text.
- Changing only help text needs no version bump.
