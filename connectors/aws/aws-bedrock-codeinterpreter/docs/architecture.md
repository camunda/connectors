# Architecture

This page covers the package layout and the architecture tests.

## Package layout

The table is the target layout under `io.camunda.connector.aws.agentcore.codeinterpreter`. The current production
classes are under `io.camunda.connector.aws.bedrock.codeinterpreter` and move to the target layout in a follow-up
change. The architecture test covers both roots.

| Package | Holds | May depend on (inside the module) |
| --- | --- | --- |
| root (no subpackage) | The connector function, which routes by mode | `model`, `oneshot`, `sandbox` |
| `model` | The template definition and the result shape of the template versions 1 to 3 | nothing in the module |
| `oneshot` | The one-shot executor. It is frozen and deleted later | `model` |
| `sandbox` | The sandbox executor | `model`, never `oneshot` |

Nothing depends on the root. `oneshot` and `sandbox` never depend on each other. Do not add a package without a row
in this table and a rule in the architecture test. Do not change `oneshot` except to keep the module building.

## Architecture tests

`CodeInterpreterArchTest` holds the ArchUnit rules for the production classes of the module. Its class Javadoc says
what it checks:

- No class depends on `io.camunda.connector.agenticai`.
- The packages of the table above depend on each other in one direction only. A class under
  `io.camunda.connector.aws.agentcore.codeinterpreter` in a package that has no layer fails the rule. The classes under
  `io.camunda.connector.aws.bedrock.codeinterpreter` are only checked for the dependency on the Agentic AI modules.
- Every package under `io.camunda.connector.aws.agentcore.codeinterpreter` except `oneshot` is null-marked.

Never add an exception to a rule. Fix the dependency. When the layout changes, change the table and the layers in the test in
the same change.
