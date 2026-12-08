# Sandbox protocol

## Purpose

The sandbox protocol is the contract between the AI Agent and a connector that runs commands in a sandbox. A sandbox
keeps its files and state across tool calls. The protocol is a document. The agent side and each connector declare their
own records. No module depends on another module for them. [ADR 024](../adr/024-sandbox-protocol-and-lifecycle.md) gives
the reasons for the decisions.

This page describes the connector side. It also describes the rules that the agent applies to sandbox calls. The model
never sees the sandbox handle. The agent adds the stored handle to each call.

## Operations

A `toolCall` input has an `operation`.

| Operation | Purpose |
| --- | --- |
| `exec` | Write input files, run a command, and read output files, in one call |
| `terminate` | End the sandbox |

If a connector gets another `operation`, it returns the error result `UNSUPPORTED_OPERATION`.

## `exec`

| Field | Required | Meaning |
| --- | --- | --- |
| `operation` | yes | `exec` |
| `requestKey` | yes | Identifies the sandbox to create |
| `handle` | no | The sandbox of an earlier result. Without a handle, the call creates the sandbox under the request key |
| `command` | no | The shell command to run. A blank value counts as absent |
| `timeout` | no | The command timeout, an ISO 8601 duration such as `PT90S`. The default is `PT60S`. The maximum is `PT4M`. A longer value becomes `PT4M`. A blank or `null` value counts as absent. A value that does not parse, zero, or a negative value returns `INVALID_REQUEST` |
| `inputs` | no | Files to write before the command: `[{path, document}]`. An empty list counts as absent |
| `outputs` | no | Paths to read after the command: `[path]`. An empty list counts as absent |

An `exec` without a handle:

```json
{
  "operation": "exec",
  "requestKey": "<request key>",
  "command": "python3 -c 'print(6 * 7)'"
}
```

An `exec` with a handle, an input, and an output:

```json
{
  "operation": "exec",
  "requestKey": "<request key>",
  "handle": "<handle>",
  "command": "python3 analyze.py > report.txt",
  "timeout": "PT2M",
  "inputs": [{ "path": "analyze.py", "document": "<document reference>" }],
  "outputs": ["report.txt"]
}
```

### What an `exec` does

An `exec` does work. It has a command, with optional inputs and outputs. Or it has outputs only. The connector rejects
these forms before it calls the sandbox service, so it creates no sandbox:

- An empty call has no command, no inputs, and no outputs. It returns `INVALID_REQUEST` with the message "This call has
  nothing to do. Send a command. Or send outputs to get files that are already in the sandbox."
- A call with inputs and no command returns `INVALID_REQUEST` with the message "Inputs need a command. Send the inputs in
  the same call as the command that uses them. Add outputs to the same call to get the result files."
- A `timeout` that does not parse, zero, or a negative `timeout` returns `INVALID_REQUEST` with the message "The timeout
  must be a positive ISO 8601 duration, for example PT90S. The maximum is PT4M. A larger value is changed to PT4M."
- An input without a `path` or without a `document` returns `INVALID_REQUEST` with the message "Each input needs a path
  and a document handle. To create a file from text, write the file in the command."

A blank `command`, an empty `inputs` list, an empty `outputs` list, and a blank or `null` `timeout` count as absent. This
applies to these checks and to the command count of the agent. The agent branches only on `SANDBOX_GONE`. The reasons are
in [ADR 024](../adr/024-sandbox-protocol-and-lifecycle.md#d3-an-exec-does-work).

### Order

The connector runs these steps in one job, in this order:

1. Check the whole call. The call-level checks are `INVALID_REQUEST`, the input paths, duplicate input paths, and the
   input sizes. An error stops the call. Its result has the handle that the call sent. If the call had no handle, the
   result has `null`.
2. Create the sandbox if the call has no handle.
3. Write the inputs, one file for each AWS call. An input error stops the call before the command runs.
4. Run the command.
5. Read the outputs. A missing output fails only its own path.

An `ok` result always has a handle. This is also true for a call with outputs only, when all output paths fail. Step 2 runs
before step 5.

### Output of a command

`output` shows only what a finished command printed. A command can reach its timeout. If partial results matter, the
command MUST write them to files. The call MUST list these files as outputs. The connector reads the outputs also after a
timeout. It also reads them after an output that was too large. The description of the `sandbox_exec` tool MUST say this.

### Limits

The limits are protocol constants. They are not configuration.

| Limit | Value |
| --- | --- |
| Command timeout | `PT60S` by default, `PT4M` at most |
| Output of a command | The last 30,000 characters of the output, with both streams merged. The connector keeps the tail when the output is available |
| Size of an input file | 8 MiB |
| Size of an output file | 8 MiB |

The timeout covers the command only. File transfers run outside it and count against the job timeout. The job timeout of
the sandbox element MUST be longer than the maximum command timeout (`PT4M`) plus the file transfers. If a job times out,
it runs again. The second run can run the command again in the same sandbox.

The connector stops a command that runs past its timeout. The result then has `timedOut: true`, `exitCode: null`, and an
empty `output`. The `exitCode` is `null` whatever the stopped task reports. The `output` is empty because a stopped task
returns no output. The connector still reads the requested outputs after the stop. A request above `PT4M` runs with
`PT4M`. `result.timeout` holds the applied duration in normalized ISO 8601 form. For example, 60 seconds is `PT1M`. If the
connector cuts an output to 30,000 characters, it sets `truncated: true`.

Sometimes the SDK cannot read the output of a task. The connector then does not stop the command. The result is a normal
`ok` result with the same shape. It has an empty `output`, `truncated: true`, and `exitCode: null`. The
connector still reads the requested outputs (see [Measured AgentCore behavior](#measured-agentcore-behavior)).

The reasons for the 8 MiB bound are in
[ADR 024](../adr/024-sandbox-protocol-and-lifecycle.md#d1-protocol-constants). Inputs use the same bound. The connector
writes the inputs one file for each AWS call. The total size of the inputs of one call has no limit.

## Rules of the agent

- An agent has at most one sandbox element. If an agent has two sandbox elements, an incident occurs when the agent
  starts.
- At most one call with a command runs in each turn. The agent rejects every later call with a command in the same turn,
  by position. It gives an error result. The call does not reach the connector. The message of the error result is "This
  call has a command, and an earlier call in this turn also has a command. Only one call with a command runs in each turn.
  Send this call again in your next turn, after you get the result of the earlier command." This error result comes from
  the agent. It has no connector result shape. The incident rule for a result outside the protocol (below) does not apply
  to it.
- Calls without a command (outputs only) can run in parallel. The order between such a call and a command call in the same
  turn is not defined. Thus the outputs that a command creates belong in the command call. The tool description MUST say
  this.
- The agent keeps one handle and a generation in the agent context. It stores them as the sandbox state
  `{key, handle, generation}` under the key `sandbox` in `AgentContext.properties`. The request key comes from a random
  key and from the generation. The agent makes the random key when it starts. How the two combine is not part of the
  protocol. The model never sees the sandbox handle, the request key, or the generation. The agent removes the sandbox
  handle from each result before the model sees it. The agent always sets `operation` to `exec` on a `sandbox_exec` call.
  It ignores `operation`, `handle`, and `requestKey` in the arguments of the model. The tool schema of the model has none
  of these three fields.
- A sandbox needs the `documents` feature of the agent. `inputs[].document` is a document parameter. Thus an agent without
  the feature stops at the existing tool check with `DOCUMENT_PARAMETER_NOT_SUPPORTED`. The model puts a document handle
  in `inputs[].document` ([ADR 018](../adr/018-document-flow.md#document-parameters)). The agent resolves the handle to
  the document reference before the job. If the handle is unknown, the agent gives an error result and no job runs.
- An `ok` result of `exec` always has a handle. The agent treats a result outside the protocol as an incident. These are
  results outside the protocol: an unknown status, `ok` without a handle, `error` without a code, or no object.
- After each turn, the agent updates the state from the results that arrived. Cancelled calls and rejected calls change
  nothing. If any result in the turn is `SANDBOX_GONE`, the agent clears the handle and raises the generation one time.
  Then the next call has no handle and has a new request key. Otherwise, if no handle is stored, the first `ok` result in
  call order stores its handle. Any other result changes nothing.

## Results and error codes

A result has this shape:

```json
{
  "status": "ok",
  "handle": "<handle>",
  "result": {
    "exitCode": 0,
    "output": "42\n",
    "timedOut": false,
    "truncated": false,
    "timeout": "PT1M",
    "outputs": [
      { "path": "report.txt", "document": "<document reference>" },
      { "path": "missing.txt", "error": { "code": "FILE_NOT_FOUND", "message": "File missing.txt not found" } }
    ]
  }
}
```

- `status` is `ok` or `error`.
- `handle` is the handle that the call used. A result always has it. If the call had no handle, the result has the handle
  of the session that the create returned. It is `null` if the call had no handle and the connector created no sandbox.
  This happens when the check of the whole call (step 1) fails.
- `result` holds `exitCode`, `output`, `timedOut`, `truncated`, `timeout`, and `outputs`. `output` is one string with both
  streams merged. `exitCode` is `null` after a timeout and when the output was too large. `timeout` is always present. It
  holds the applied duration in normalized ISO 8601 form.
- `outputs` has one entry for each requested path. The entry is `{path, document}`. If the connector could not read the
  path, the entry is `{path, error: {code, message}}`. The call keeps `status: ok` in that case.
- An error result has `error: {code, message}` and no `result`.

### Error codes

A call-level error stops the whole call and returns `status: error`. A per-output error fails one output entry only.

| Code | When | Level |
| --- | --- | --- |
| `SANDBOX_GONE` | The sandbox of the given handle has ended, or the sandbox that the request key returned has ended | Call |
| `UNSUPPORTED_OPERATION` | The `operation` is not `exec` or `terminate` | Call |
| `INVALID_REQUEST` | The call is empty, the call has inputs without a command, an input has no `path` or no `document`, or `timeout` is not a positive ISO 8601 duration | Call |
| `INVALID_PATH` | A path is not valid for the sandbox. The message is "A path must be relative to the working directory of the command. Do not use an absolute path. Do not use '..' in a path." | Call for an input, per output for an output |
| `DUPLICATE_PATH` | Two inputs have the same path. The check compares the paths as given, as literal strings | Call |
| `DOCUMENT_TOO_LARGE` | A file is larger than 8 MiB | Call for an input, per output for an output |
| `FILE_NOT_FOUND` | An output path does not exist | Per output |
| `NOT_A_FILE` | An output path is a directory | Per output |

An input error stops the call before the command runs. The result has the handle that the call sent. If the call had no
handle, the result has `null`. This example is for a call that sent a handle:

```json
{
  "status": "error",
  "handle": "<handle>",
  "error": { "code": "DUPLICATE_PATH", "message": "The input path data.csv appears twice." }
}
```

An unknown operation:

```json
{
  "status": "error",
  "handle": null,
  "error": { "code": "UNSUPPORTED_OPERATION", "message": "Unsupported operation: upload" }
}
```

A failure that no code above names is not a result. It raises an incident with the cause of the failure.

## Model view

The model sees one tool, `sandbox_exec`. Its arguments are `command`, `inputs`, `outputs`, and `timeout`. All are
optional. The schema has no `operation`, no `handle`, and no `requestKey`. This is a call as the model sends it:

```json
{
  "command": "python plot.py",
  "inputs": [{ "path": "data.csv", "document": "<document handle>" }],
  "outputs": ["chart.png"],
  "timeout": "PT2M"
}
```

`<document handle>` is the document handle that the model read in an earlier message. It has a `type` and an `id`
([ADR 018](../adr/018-document-flow.md#the-model-reads-handles-only)). This is the result as the model sees it:

```json
{
  "exitCode": 0,
  "output": "saved chart.png\n",
  "timedOut": false,
  "truncated": false,
  "timeout": "PT2M",
  "outputs": [
    { "path": "chart.png", "document": "<document handle>" },
    { "path": "report.txt", "error": { "code": "FILE_NOT_FOUND", "message": "File report.txt not found" } }
  ]
}
```

This is an error result as the model sees it. Here, two inputs have the same path:

```json
{
  "error": { "code": "DUPLICATE_PATH", "message": "The input path data.csv appears twice." }
}
```

The agent changes the call and the result between the model view and the connector view:

- On the call, the agent adds `operation: exec`. It adds the stored `requestKey`. It adds the stored `handle` if it has
  one. It replaces each handle in `inputs[].document` with the document reference. It ignores `operation`, `handle`, and
  `requestKey` in the arguments of the model.
- On the result, the agent removes `status` and `handle`. It keeps the handle in the agent context. It replaces each
  reference in `outputs[].document` with a document handle. An error result keeps only `error`.
  The agent replaces the message of a `SANDBOX_GONE` error with the replaced-sandbox notice (see below).
- The agent makes some error results itself. Examples are the rejection of a later command call in a turn and an unknown
  document handle. These results have no connector result shape. No job runs for them.

## Sandbox lifecycle

### Creation

A call without a handle creates the sandbox under its request key. A retried job and parallel calls with the same key and
the same creation parameters get the same sandbox. A connector MUST send the same creation
parameters for every create under one request key. The protocol does not define how to compose the request key.

### Lifetime and a gone sandbox

A sandbox has a fixed lifetime from its creation. This is the session lifetime. Use of the sandbox does not extend it. The
sandbox has no idle timeout. After the lifetime ends or after a terminate, a call can name the sandbox. A call can also
create it again under its request key. In both cases the call returns `SANDBOX_GONE` with the handle of the ended sandbox:

```json
{
  "status": "error",
  "handle": "<handle>",
  "error": { "code": "SANDBOX_GONE", "message": "The sandbox has ended." }
}
```

The connector never creates a sandbox for a handle that is gone.

The model does not get this message. The agent replaces it with the replaced-sandbox notice: "A new, empty sandbox
replaces the old one. The earlier files are lost. Upload the documents again. The call did not run."

In the measurement, a create with a used request key returned the ended session. This was true after a stop and after an
expiry. AgentCore documents no window for this (see
[Token lifetime](../adr/024-sandbox-protocol-and-lifecycle.md#follow-up)). After `SANDBOX_GONE`, the next call MUST have no
handle and MUST have a new request key. Then it gets a new sandbox. The agent does this through the per-turn rule.

### Termination

`terminate` ends the sandbox. Only a modeled step sends it. The connector never ends a sandbox on its own after a job (see
[ADR 024](../adr/024-sandbox-protocol-and-lifecycle.md#decision-outcome)). The step runs after the agent ends. The agent
leaves the sandbox open. A sandbox task in the process ends it:

```mermaid
flowchart LR
    A[AI Agent] -->|"agent ends"| B["Sandbox task: terminate"]
    B --> C[Process continues]
```

The task reads the handle from the response of the agent, at `agent.context.properties.sandbox.handle`. Then it sends the
handle. This path assumes the default result variable `agent`. If the result variable has another name, use that name. The
terminate step MUST use the region, the credentials, and the interpreter identifier of the sandbox element:

```json
{ "operation": "terminate", "handle": "<handle from the agent context>" }
```

The result has no `result` field. It has the handle. If the call had no handle, the result has `handle: null`:

```json
{ "status": "ok", "handle": "<handle>" }
```

The AI Agent Sub-process flavor shows the agent context only if "Include agent context" is on. Thus a terminate step after
it MUST have that option on. The AI Agent Task flavor needs nothing. If the option is off, the step sends no handle and
returns `ok`. The session then runs until its lifetime ends.

`terminate` returns `ok` for a sandbox that is already gone. It also returns `ok` for a call without a handle. If no step
ends a sandbox, the sandbox stops when its session lifetime ends.

## Gateway marker

The element of a sandbox tool has the extension property `io.camunda.agenticai.gateway.type` with the value `sandbox`. The
agent uses it to recognize the tool as a sandbox tool.

## AgentCore connector

The AgentCore connector uses the AgentCore session ID as the handle. It creates the session with a client token. The
token comes from the request key. It is the lowercase hex SHA-256 of the key, 64 characters from `[0-9a-f]`. Every key
gives a valid token.

AgentCore gives no dedicated error code for an inactive session or for the two file errors. The connector recognizes them
by the message text that AgentCore returns:

| Protocol code | AgentCore answer |
| --- | --- |
| `SANDBOX_GONE` | `ValidationException` with the message "Code interpreter session ... is not active" |
| `FILE_NOT_FOUND` | A result with `isError` and the message "File ... not found" |
| `NOT_A_FILE` | A result with `isError` and the message "Path ... is not a file" |

The `output` of a command comes from the structured content of the task. For a `completed` task, it is `stdout`. For a
`failed` task, it is `stderr`. The connector cuts it to the last 30,000 characters.

The connector logs no command, no output, and no file content. If the connector does not recognize an error, an incident
occurs. The text of the incident names the session ID, which is the handle, and the AWS error. A task with a non-zero exit
code has the status `failed`. It is a normal `ok` result with its exit code. It is never an incident.

The standalone operation "Terminate session" of the AgentCore connector implements `terminate`. It takes the handle as the
session ID. The default of the session ID field is `agent.context.properties.sandbox.handle`.

`terminate` of a stopped session: AgentCore answers a second stop with `ConflictException` (409). The connector counts
that answer as gone and returns `ok`.

In the connector mode "AI Agent tool", the connector names the session
`Camunda-AiAgentSandbox-{processInstanceKey}-{elementId}`. It cuts the name to 100 characters. This is the maximum length
of `name` in the AWS API reference, which documents no pattern. The creation parameters are the interpreter identifier,
the session name, and the session timeout. An agent has at most one sandbox element. Thus every create under one request
key comes from one element and sends the same parameters. Two events change the parameters. One event is a value given as
an expression that changes between the jobs of one agent. The other event is a process migration that changes the element
ID or the timeout. After such an event, the next create under the same key fails with `ConflictException` (409) and raises
an incident. Only a change of the name and the timeout together was measured (see
[Single creation parameter change](../adr/024-sandbox-protocol-and-lifecycle.md#follow-up)). After a change of the
interpreter, a call with a stored handle reaches the other interpreter with the old session ID. This is expected to give
`ResourceNotFoundException` (404) and an incident. A create is expected to give 409. Neither outcome is measured.

The connector parses `timeout` itself. Thus every bad value reaches the `INVALID_REQUEST` check.

The connector checks every input path and output path before any AWS call. These paths return `INVALID_PATH`: an empty
path, an absolute path (a path that starts with `/`), and a path with a `..` segment. For an input, this is a call-level
error. For an output, it is the error entry of that output. AgentCore itself rejects an absolute path. It accepts a nested
path whose parent folder does not exist (see [Measured AgentCore behavior](#measured-agentcore-behavior)). The connector
does not recognize other AgentCore rejections of a path. They raise an incident (see
[Path rejections by AgentCore](../adr/024-sandbox-protocol-and-lifecycle.md#follow-up)).

The connector MUST find the size of each output before it reads the output (see
[Output size before read](../adr/024-sandbox-protocol-and-lifecycle.md#follow-up)). For a file larger than 8 MiB, it returns
the per-output `DOCUMENT_TOO_LARGE` and does not read the file. So the read stays below the parser limit of the SDK.
The check uses the size at the time of the check. A file can grow after the check. If a read still fails on the parser
limit of the SDK, the connector returns the per-output `DOCUMENT_TOO_LARGE`. The session stays ready (measured).

The session timeout of the connector sets the session lifetime. AgentCore
[ends the session after the timeout, regardless of ongoing activity](https://docs.aws.amazon.com/bedrock-agentcore/latest/APIReference/API_StartCodeInterpreterSession.html).
It accepts 1 to 28,800 seconds (8 hours). It recommends at least 60 seconds. The default in the connector mode "AI Agent
tool" is 15 minutes. Set the timeout to cover the whole agent run.

### Security

- The connector sends no AWS credentials and no environment into the sandbox.
- A custom code interpreter has an execution role. [Code in the sandbox can reach the credentials of that
  role](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/code-interpreter-s3-integration.html). Give the role
  only the permissions that the code needs.
- The network mode of the interpreter decides which network the code reaches. The Public network mode reaches the
  internet. The Sandbox network mode has limited external access, for example to Amazon S3.

## Measured AgentCore behavior

The answers come from a measurement against a real AWS account on 2026-12-07 in us-east-1. The measurement used the AWS SDK
for Java `bedrockagentcore` 2.59.16 and the default interpreter `aws.codeinterpreter.v1`. The class
`AgentCoreSandboxBehaviorTest` in `connectors/aws/aws-bedrock-codeinterpreter` checks the answers against AWS, one test
for each answer. It needs credentials and the variable `AGENTCORE_MEASUREMENT_REGION`. A normal build skips it. Run it
again after a change of the SDK or of AWS. The test does not check these parts of the table: the maximum token length,
the rejected token characters, the 64 MiB write, and the command timeout. They come from the first measurement only.

| Question | Answer | AWS response |
| --- | --- | --- |
| Client token length | 33 to 256 characters | 32: `ValidationException` 400, "Member must have length greater than or equal to 33". 257: the maximum is 256 |
| Client token characters | Letters, digits, and single or repeated `-` between them | Pattern `[a-zA-Z0-9](-*[a-zA-Z0-9]){0,256}`. `_`, `:`, `.` and `/` give `ValidationException` 400. A 64-character lowercase hex SHA-256 fits |
| Same token, same parameters | The same session ID | The create returns the first ID |
| Same token, other name and timeout | Rejected | `ConflictException` 409, "Same client token used with different request parameters" |
| Same token after a stop or an expiry | The same session ID, which is ended | The create returns the ended ID and no new session |
| Same token, 5 parallel creates | One session ID for all 5, no exception | 5 times the same ID |
| Session timeout of 60 seconds | Accepted, and the session ends on time | Status `TERMINATED` at the first poll after 61 seconds |
| Command, write, or read on an expired or stopped session | Rejected | `ValidationException` 400, "Code interpreter session ... is not active", the same for all three calls |
| Stop of an expired session | Succeeds | |
| Second stop of a stopped session | Rejected | `ConflictException` 409, "Session already terminated" |
| Call to an unknown session ID | Rejected | `ResourceNotFoundException` 404, "Session not found for code interpreter" |
| Command timeout | None in the API. The timeout is on the connector side | `startCommandExecution`, `getTask`, and `stopTask` take no timeout |
| `stopTask` on a running command | The task ends at once with status `canceled`, and the process is gone | The session still runs commands |
| `stopTask` on a command that ignores SIGTERM | The task ends at once with status `failed` and exit code 137 | The process is gone |
| Command output | In the structured content of the result | `taskId`, `taskStatus` (lower case), `exitCode`, `stdout`, and `stderr` |
| Output of a stopped task | None | The text block says only "Task is working" or "Task is canceled", and the structured `stdout` is empty |
| Task that ends in time with exit code 0 | Status `completed` | Both streams are merged into the structured `stdout` |
| Task with a non-zero exit code | Status `failed`, `isError` true, the exit code set | Both streams are merged into the structured `stderr` |
| Large command output | 50,000 characters come back in full. 25 MiB fails in the SDK client | 50,000: structured `stdout` and the text block each hold all 50,000 characters. 25 MiB: `getTask` fails with `SdkClientException` "Illegal payload size: 52428975", and the session stays ready |
| Write to a nested path with a missing parent | Accepted, and the parents are created | `src/nested/main.py` was written and could be read |
| Write to an absolute path | Rejected by AgentCore | Result with `isError`: "Error executing tool write_files: Invalid file path: potential path traversal detected" |
| Largest write (`writeFiles`) | 64 MiB accepted, the ceiling of the measurement | The byte count in the sandbox is exact |
| Largest read (`readFiles`) | 8 MiB read exactly. 16 MiB fails in the SDK | `SdkClientException` caused by `StreamConstraintsException`: "String value length (20051112) exceeds the maximum allowed (20000000)". This is the JSON parser limit of the SDK on the base64 payload. It is not an AWS rejection. The session stays ready |
| Read result shape | One `resource` block with the data in `blob` | MIME type `application/octet-stream` |
| Read of a missing path | A result with `isError` and one text block | "Error executing tool read_files: File does-not-exist.txt not found" |
| Read of a directory | A result with `isError` and one text block | "Error executing tool read_files: Path probe-directory is not a file" |

The AWS documentation agrees with these answers where it covers them. It covers the token length and pattern, the range of
the session timeout, and the fixed session lifetime. It does not document an error code for an inactive session. It does
not document a window for how long a client token keeps its ended session. It does not document the behavior of
`stopTask`. The [AgentCore limits](https://docs.aws.amazon.com/bedrock-agentcore/latest/devguide/bedrock-agentcore-limits.html)
list the quotas of an account.

## Related

- [ADR 024](../adr/024-sandbox-protocol-and-lifecycle.md): the decisions behind this page.
- [Extension points](extension-points.md#gateway-tool-pattern): the gateway tool pattern and the gateway extension
  property.
