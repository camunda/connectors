# Element Template Generator Maven Plugin

This plugin
generates [Connector Templates](https://docs.camunda.io/docs/components/connectors/custom-built-connectors/connector-templates/)
based on Connector code.

To use the plugin, your Connector must be annotated with `@ElementTemplate` annotation.
See the [Element Template Generator](../core) module for more information.

## How to Build a Connector's Element Templates

To build the actual element templates, you need to add the `element-template-generator-maven-plugin` to your project's
`pom.xml` file. The plugin will generate the element templates based on the Connector classes in your project.
Then run the following command in the root directory of your project:

```bash
mvn clean install
```

The generated element templates will be stored in the `element-templates` directory inside your project's base
directory.

## Usage

Add the following plugin to your `pom.xml`:

```xml

<plugin>
  <groupId>io.camunda.connector</groupId>
  <artifactId>element-template-generator-maven-plugin</artifactId>
  <version>${version}</version>
  <executions>
    <execution>
      <goals>
        <goal>generate-templates</goal>
      </goals>
    </execution>
  </executions>
  <configuration>
    <connectors>
      <connector>
        <connectorClass>io.camunda.connector.MyConnector</connectorClass>
      </connector>
    </connectors>
  </configuration>
</plugin>
```

Edit the `connectorClass` element to point to your Connector class. You can specify multiple
classes if you have more than one Connector in one project.

By default, the generated element template will be placed in `element-templates` directory inside
your project's base directory. You can change the output directory by setting the `outputDirectory`
configuration parameter.

## Standalone User Tasks

Set `connectorClass` to the fully qualified name of a
[User Task descriptor](../annotations/README.md#user-task-templates).
For example, use the following entry inside `<connectors>`:

```xml
<connector>
  <connectorClass>org.example.ManagedTask</connectorClass>
</connector>
```

The plugin automatically skips Connector SPI registration in `META-INF/services`
for both User Task implementations. Leave `generateHybridTemplates` at its default
of `false`. Hybrid generation is unsupported for User Tasks.

## Accessing classes from other modules

If your Connector definition references classes from other modules, the plugin will not be able
to find them automatically. You can add direct dependencies of your project to the plugin classpath
by adding the following configuration to the plugin:

```xml

<configuration>
  <connectorClasses>
    <connectorClass>io.camunda.connector.MyConnector</connectorClass>
  </connectorClasses>
  <includeDependencies>
    <includeDependency>io.camunda.connector:my-connector-library</includeDependency>
  </includeDependencies>
</configuration>
```

Note that the plugin will not resolve transitive dependencies of the specified dependencies.

## Hybrid mode

If you want to generate an element template for a Connector that should work in Hybrid mode
(multiple runtimes running against the same Camunda cluster), you can use the
`generate-hybrid-templates` parameter:

```xml

<configuration>
  <connectors>
    <connector>
      <connectorClass>io.camunda.connector.MyConnector</connectorClass>
      <generateHybridTemplates>true</generateHybridTemplates>
    </connector>
  </connectors>
</configuration>
```

The default value is `false`.

Note that if this parameter is set to `true`, both element templates (normal one and hybrid one)
will be generated.

## Custom file name

By default, the generated element template will be stored in a file with a name derived from
the element template ID (configurable via `@ElementTemplate` annotation). You can override
the file name by setting the `templateFileName` configuration parameter:

```xml

<configuration>
  <connectorClasses>
    <connectorClass>io.camunda.connector.MyConnector</connectorClass>
    <templateFileName>my-custom-template</templateFileName>
  </connectorClasses>
</configuration>
```

In this case, the generated element template will be stored in `my-custom-template.json`.

If used together with `generateHybridTemplates`, the file name of the hybrid template will be
`my-custom-template-hybrid.json`.

If the element template is generated for multiple element types, the file name will be
`my-custom-template-<element-type>.json`. If used together with `generateHybridTemplates`, the
file name of the hybrid template will be `my-custom-template-<element-type>-hybrid.json`.

## Prevent generation of META-INF file

If the connector is meant to function as spring bean only (because it needs to inject beans in order to function properly), you will have to prevent the generation of the META-INF file for SPI.

This can be done like this:

```xml

<configuration>
  <connectors>
    <connector>
      <connectorClass>io.camunda.connector.MyConnector</connectorClass>
      <writeMetaInfFileGeneration>false</writeMetaInfFileGeneration>
    </connector>
  </connectors>
</configuration>
```

By default, the plugin creates the corresponding META-INF file for Connectors.
It automatically skips SPI registration for [standalone User Tasks](#standalone-user-tasks).
