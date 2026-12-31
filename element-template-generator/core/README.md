# Element Template Generator

This is a tool to generate [element templates](https://docs.camunda.io/docs/components/connectors/custom-built-connectors/connector-templates/)
based on the Connector Java code or a standalone User Task descriptor.

> **Annotations:** the annotations that configure the generator (`@ElementTemplate`, `@TemplateProperty`,
> `@TemplateDocumentProperty`, ...) are defined in the
> [`element-template-generator-annotations`](../annotations) module. Their reference, including
> attributes, defaults and examples, is in the [annotations README](../annotations/README.md).

## Prerequisites

To make use of the Template Generator, your Connector must:
- Define data models for Connector inputs by means of a Java class that is used to deserialize the input JSON;
- Generally rely on the `bindVariables` method of the `OutboundConnectorContext` (and not the low-level `getVariables` method);
- Be annotated with the `@ElementTemplate` annotation (see the [annotations README](../annotations/README.md#elementtemplate)).

Use `@OutboundConnector` or `@InboundConnector` on the Connector implementation.

For a [standalone User Task](../annotations/README.md#user-task-templates), annotate a plain Java
class with `@ElementTemplate` and set the target element type to `BpmnType.USER_TASK`.
Use `inputDataClass` to declare any input models. No Connector SDK interface is required.

## Usage

For most use cases, we recommend using the [Maven plugin](../maven-plugin) to invoke the Template Generator.

The Generator can be invoked directly from Java code as well. To do so, create an instance of the
`ClassBasedTemplateGenerator` class and invoke its `generate` method.

```java
var generator = new ClassBasedTemplateGenerator();
var templates = generator.generate(MyConnectorFunction.class);
```

The generator returns a list of templates, one per configured element type.
Each template can be serialized using Jackson (with `ElementTemplateModule`) or any other JSON library.

For standalone User Tasks, pass the [descriptor class](../annotations/README.md#user-task-templates)
to the same method, for example `generator.generate(ManagedTask.class)`.

## Default type mapping

Without additional annotations, the generator converts the Connector input data model using the default
rules. See [Property types](../annotations/README.md#property-types) for the mapping table and for
customization via `@TemplateProperty`.

## Additional default properties

For Connectors, the Template Generator adds additional default properties to the generated Element Template. These
properties are not part of the Connector input data model, but are required by the Connector Runtime
to execute the Connector. The following properties are added by default.

Standalone User Task templates do not receive these Connector-specific properties.
Declare their inputs and task headers explicitly.

### Outbound connectors
- `errorExpression` - Expression that is evaluated to determine if the Connector invocation failed.
- `resultVariable` - Name of the variable that is used to store the Connector invocation result.
- `resultExpression` - Expression that is evaluated to determine the Connector invocation result.

### Inbound connectors
- `resultVariable` - Name of the variable that is used to store the Connector invocation result.
- `resultExpression` - Expression that is evaluated to determine the Connector invocation result.
- `activationCondition` - Expression that is evaluated to determine if the Connector should be invoked.
- `correlationKeyExpression` - Expression that is evaluated to determine the correlation key from the inbound message payload.
- `correlationKey` - Message correlation key, compared against the `correlationKeyExpression` result during message correlation.
- `messageIdExpression` - Expression that is evaluated to determine the message ID from the process instance variables.

Message-related properties are only added to templates that target element types which contain messages,
like message start events or message catch events.

## Property binding

By default, properties of outbound Connectors and User Tasks are bound to a Zeebe input
(`zeebe:input` mapping). Inbound Connectors use `zeebe:property`. The binding name is derived from the
field name. Use `@TemplateProperty.binding` to override the name. Standalone User Tasks can also
declare a `zeebe:taskHeader` with an explicit, non-blank `key`.

For a Camunda-managed User Task, declare a hidden `zeebe:userTask` marker and any
`zeebe:taskListener` bindings. See the [binding reference](../annotations/README.md#property-bindings).

## Element Template DSL

This module defines a DSL for building element templates programmatically. The starting point is the
`ElementTemplate` class. You can use the DSL directly to build the template and then invoke
the `build` method. The resulting `ElementTemplate` object can be serialized to JSON using Jackson
(pre-configured) or any other JSON library (would require custom configuration).
