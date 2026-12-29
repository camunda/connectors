# Implementation rules

This page covers how to approach a change, code design, null safety and ErrorProne.

## How to approach a change

Build the smallest complete change that meets the issue or the request.

- Start with the class that already holds the responsibility, and check for reusable code before you add any.
- Add nothing that the request does not ask for: no speculative capability, no option nobody needs, no error handling
  for a value that the types already exclude. In `@NullMarked` code, write no null check for a parameter without
  `@Nullable`.
- Add a helper, type or boundary only when it hides a decision, isolates I/O or states a contract that the change
  needs. Keep one-use logic inline when it reads clearly. Add an interface only for an extension point or for a seam
  with two or more implementations in production code.
- When the request asks for more than the goal needs, say so at design time and propose a lighter way.
- Change only what the request needs. Do not improve adjacent code, comments or formatting. Ask before a refactor,
  also a small one. Tell about unrelated dead code and leave it. Remove what your change made unused.
- Name each place that the change must reach: the template versions that expose the capability, the one-shot and the
  sandbox mode, and running process instances. A process on an earlier connector version continues without
  redeployment, so a new field or capability changes nothing when nobody sets it.

## Code design

- **Names predict behavior.** A reader predicts what a method does from its name and signature. Name the outcome. Do
  not give a method that makes a decision a generic name such as `handle`, `process` or `do`. Overloads of one name do
  the same thing. A test name states the scenario and the expected outcome.
- **One level of abstraction per method.** A method calls named operations in order, or does one operation.
- **One home per piece of logic.** When a rule must hold on more than one path, one function enforces it and each path
  calls it. Do not copy a sequence of operations.
- **Immutable values.** Use records for values. A method returns a new value and does not change its arguments.
- **Outcomes as types.** When a step has more than one expected outcome, return a sealed type and match it with a
  `switch` without `default`. Use an exception only for an error.
- **Narrow surface.** Make a type or member public only when code in another package calls it. Do not add a public
  member that only tests call. Add no `*Util` class: put a function on the type it is about.
- **Order of members.** Constants, fields, constructors, then methods. Nested types go at the end.
- **Parse structured values.** Parse a URL or a path, and build the result with the API for it. Do not join strings or
  check suffixes.
- **LLM input is untrusted.** Tool input that a model wrote (code, shell commands, paths, sizes) is data. Validate it
  at the boundary of the connector, and return a mistake of the model as a tool result as the protocol says.
- **Compare SDK enums as enums.** Do not compare `...AsString()` values with hard-coded strings, because the wire
  casing differs from the enum names.
- **Claim only what AWS enforces.** Do not state a guarantee (ordering, idempotency, fencing) in code or docs that the
  service does not give. The measured behavior is on the protocol page.

## Null safety

Every package under `io.camunda.connector.aws.agentcore.codeinterpreter` except `oneshot` is `@NullMarked` through its
own `package-info.java`. `oneshot` stays unmarked until it is deleted. `@NullMarked` does not apply to subpackages, so
each package has its own file. The classes under `io.camunda.connector.aws.bedrock.codeinterpreter` are not marked.

- Mark each field, parameter and return type that can be absent with `@Nullable` from `org.jspecify.annotations`.
- Fix a null-safety error by handling the null. Do not suppress it.
- `@NullUnmarked` is a named deferral only. Add a comment that says why, and file a follow-up issue.
- For a third-party API without nullability annotations, read its source to find the real contract.
- `Optional` is only a return type. Use `@Nullable` for fields and parameters.
- A direct `org.jspecify:jspecify` dependency is needed once the first marked package exists, because
  `dependency:analyze` fails on an undeclared use.

## ErrorProne

ErrorProne and NullAway run in the `main` and the test compilation, and `-Werror` makes each warning fail the build.
NullAway checks only `@NullMarked` packages. Fix a finding. To suppress it, use `@SuppressWarnings("<CheckName>")` on
the narrowest scope and state the reason in the PR. A suppression needs a human review (see
[Human review required](code-review.md#human-review-required)).
