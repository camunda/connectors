# Document references by default in the v2 templates

* Deciders: Agentic AI Team
* Date: Dec 11, 2026

## Status

**Accepted**. Extends [ADR 018](018-document-flow.md), which stays as it is.

## Context and Problem Statement

[ADR 018](018-document-flow.md#document-references-per-agent) gives each v2 agent a checkbox *Use document references*
(`data.documents.references`, on by default) and a dropdown *User prompt delivery* that shows only while the checkbox is
selected. The checkbox asks the process designer to decide how the model handles documents, before they have seen the
model work with them. Most process designers cannot make this decision without background, and it raised questions in
early testing. The group *Documents* holds the two options, apart from the user prompt that they apply to.

## Decision Drivers

* **A process designer sets no option that needs background.** The template has a good default and no choice that the
  designer cannot judge.
* **Deployed processes keep their behavior.** An element of an 8.10 template has no `data.documents`, and a running
  process does not change when the connector is updated.
* **One way to model the same agent.** The same element does not get two outcomes depending on which tool updated it.
* **The Modeler tells the user about a changed default.** A template update that turns references on is announced.

## Considered Options

1. A hidden property `data.documents.references` with the value `=true` in the v2 templates.
2. Keep the checkbox and change nothing else.
3. Remove the property from the templates and change the default of a missing value to on.

## Decision Outcome

Chosen option: **Option 1, the hidden property with the value `=true`**, because the template sets the default and the
process designer sees no option, while a missing value stays off and deployed processes keep their behavior.

Option 2 keeps the question. Option 3 turns references on for every deployed element that has no value, so a process
that ran on 8.10 behavior changes without a template update.

### D1: The template sets document references and hides the option

The v2 templates set `data.documents.references` in a hidden property with the FEEL value `=true`, so the input
evaluates to a boolean. The Java record `DocumentsConfiguration` and the binding stay as they are. A missing value stays
off ([ADR 018](018-document-flow.md#document-references-per-agent)), so an element that was deployed without the
property keeps its behavior until the process designer updates the element template.

### D2: A template update turns references on and says so

An update of the element template to this version adds the hidden property, so the element then has document references
on. The `updatePaths` entry of the template version tells the user in the Modeler that the model now gets documents as
references, how to send the documents of the user prompt with the prompt, and that only Camunda documents are supported.

The migration recipes of the v2 templates no longer set `data.documents.references` to `false`. A recipe entry
that clears the value would give the same element two outcomes, depending on whether the Modeler or c8ctl updated it.

### D3: The delivery moves to the user prompt

The dropdown for the delivery of the user prompt moves to the group *User prompt*, after the field *Documents*, with the
label *Document delivery*. It has no condition, because the references are always on in the template. The binding
`data.documents.userPromptDelivery` stays.

### D4: Opting out needs a custom element template

The provided templates have no option to turn references off. A process designer who needs it uses a custom element
template that sets `data.documents.references` to `false` and the delivery to `content`; the request validation keeps
rejecting the delivery `reference` without references. An input that a user adds by hand to an element of the
provided template is removed by the next update of the template.

## Consequences

* A new element of a v2 template gets references on without a choice. A process designer who reads the *Document delivery*
  dropdown sees one option about documents.
* A template update turns references on for an element that had none, and the `updatePaths` entry is the only
  announcement. An agent instance that is already running keeps its features.
* The reasons to turn references off no longer have an option in the provided templates: a process without documents
  (no effect on the model), a model that handles tool calls poorly, and a reviewed process that must keep the behavior
  of 8.10. The last one stays on its template version, or uses a custom element template.
