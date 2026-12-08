# Sandbox protocol and lifecycle

* Deciders: Agentic AI Team
* Date: Dec 7, 2026

## Status

**Accepted**.

## Context and Problem Statement

The AI Agent needs a sandbox that keeps files and state across tool calls. The model writes a file in one call. In the
next call, it runs a command on the file. Today, the AWS Bedrock AgentCore code interpreter connector runs code one time.
It creates a session, runs the code, and stops the session in one job. A sandbox that lives across calls needs a contract
between the agent side and a sandbox connector. More than one sandbox connector can implement this contract. The AWS
module does not depend on the agentic AI modules.

For sandboxes, this ADR answers part of the follow-up "State of a tool per agent instance" of
[ADR 016](016-runtime-tools.md). The agent keeps one handle and a generation in the agent context. The sandbox handling
of the agent owns them. The general per-tool state of that follow-up stays open.

The contract has to answer four questions:

1. Who creates the sandbox, and how does a retried or parallel call get the same sandbox?
2. What happens when the sandbox is gone?
3. How does a sandbox end?
4. How does the contract set the limits on time, output, and file size?

## Decision Drivers

* **Idempotent creation**: a retried job and parallel tool calls with the same parameters get one sandbox, not several.
* **No silent state loss**: the agent never continues in an empty sandbox that replaced a lost sandbox.
* **Input errors are results**: a mistake of the model reaches the model as a tool result. It never raises an incident.
* **Fewest tool calls**: the connector rejects a call that cannot do useful work. The message tells the model what to
  send.
* **Bounded cost and output**: the command timeout, the output size, and the file size are protocol constants.
* **Deployed processes run unchanged**: a process on an existing template version keeps its one-shot behavior.
* **No code dependency between modules**: the AWS module and the agentic AI modules agree on a document.

## Considered Options

1. The protocol as a document, with each side declaring its own records, or a shared Java module.
2. Creation on the first `exec` under a client token, an explicit create step, or creation at agent start.
3. For a gone sandbox: return `SANDBOX_GONE`, or create a new sandbox transparently.
4. Ending a sandbox: a modeled `terminate` step and the session lifetime, or a stop by the connector after each job.
5. The tools of the model: one `exec` tool, or three tools for upload, run, and download.
6. The request key: derived from a random key of the agent and a generation, or from the agent instance key.
7. The state of the agent: updated after each turn from all results, or updated for each result.
8. Commands in one turn: one at a time, or in parallel.

## Decision Outcome

Chosen options:

* **1, the document with own records.**
* **2, creation on the first `exec` under a client token that comes from the request key.**
* **3, `SANDBOX_GONE` with the handle of the ended sandbox.**
* **4, a modeled `terminate` step and the session lifetime.**
* **5, one `exec` tool.**
* **6, a request key from a random key and a generation.**
* **7, the update after each turn.**
* **8, one command per turn.**

The agent makes a random key when it starts. The request key comes from this key and a generation. After `SANDBOX_GONE`,
the agent raises the generation. This gives a new request key. A retried job makes the same key again. The
[sandbox protocol](../architecture/sandbox-protocol.md) holds the facts: operations, fields, rules of the agent, limits,
error codes, and the measured AgentCore behavior.

Option 1 keeps the AWS module free of a dependency on the agentic AI modules. A shared module would couple their release
cycles for a few records.

Option 2 needs no create step and no separate tool for the model. It depends on AgentCore. AgentCore must return one
session for one client token with the same parameters. This must be true for sequential creates and for parallel creates.
A measurement against AWS confirmed this with one session name and one timeout. An explicit create step adds a tool call.
It also adds a second place where a retry can go wrong. Creation at agent start would create sandboxes that no call uses.
It would also make a start failure fail the agent. Deduplication by client token makes it unnecessary.

Option 3 makes the loss visible. A new sandbox that replaces the old sandbox without notice has none of the files and processes
of the old sandbox. The model would work on a false assumption.

Option 4 puts the end of the sandbox in the process model, where the developer can see it. A stop after each job would end
a sandbox that a later call needs.

Three tools (option 5) race when the model calls them in parallel. They also cost extra model turns.

A request key from the agent instance key (option 6) collides. Engine keys repeat across clusters that share an AWS
account. Thus the agent uses a random key.

An update for each result (option 7) can store a dead handle. The dead handle can come from a parallel result or from the
result of an interrupted call. Thus the agent updates one time for each turn.

Parallel commands (option 8) interfere in one sandbox. The second command of a sequence must not run without the first
command. Thus the agent counts commands by position and runs the first command. An agent has one sandbox element, because
one request key has one set of creation parameters.

Every call has `operation`. A connector rejects an unknown `operation` with `UNSUPPORTED_OPERATION`. Thus a later
operation never runs as `exec` on an older connector.

### D1: Protocol constants

The command timeout is an ISO 8601 duration. The default is `PT60S`. The maximum is `PT4M`. A longer value becomes the
maximum. A value that does not parse, or a value that is not positive, is an input error.

The output of a command is one merged text. It keeps its last 30,000 characters. AgentCore merges the two streams. It
gives no output for a stopped task. Thus the protocol has no separate streams, and the output is empty on a timeout.

Sometimes the SDK cannot read the output of a task. In that case, the output is empty and `truncated` is set. No incident
occurs, because the model can still work with the output files.

A file is at most 8 MiB in each direction. The limits are protocol constants. They are not configuration. Thus the model
and the agent can rely on them.

The 8 MiB bound comes from a measurement of reads. The AWS SDK for Java cannot parse a read response above about 15 MB of
file content. 8 MiB is below that value with margin.

### D2: Fixed lifetime and one sandbox per request key

An AgentCore session ends after its session timeout. The count starts when the session is created. AgentCore has no idle timeout.
Thus use of the sandbox does not extend its life. The call after the end returns `SANDBOX_GONE` with the handle.

In the measurement, AgentCore returned the ended session for a client token that an ended session used. This was true
after a stop and after an expiry. AgentCore documents no window for this. After `SANDBOX_GONE`, the caller starts again
with a new request key.

### D3: An `exec` does work

An `exec` has a command, with optional inputs and outputs. Or it has outputs only. The connector rejects an empty call
with `INVALID_REQUEST`. It also rejects inputs without a command with `INVALID_REQUEST`. It does this before any AWS call, so it creates no
sandbox. The message says what to send instead. A call that only transfers inputs costs a tool call. It produces nothing
that the model can use until the next call.

### D4: Recognition of AgentCore errors by message text

AgentCore has no dedicated error codes for these cases: an inactive session, a missing file, and a path that is not a
file. The AgentCore connector recognizes them by the measured message text. It maps them to `SANDBOX_GONE`,
`FILE_NOT_FOUND`, and `NOT_A_FILE`. If the connector does not recognize a failure, it raises an incident with the AWS
error code and the message. Thus a change of text shows up as an incident. It does not show up as a wrong result.

## Consequences

* A sandbox exists only when a process models a sandbox element. Deployed AgentCore templates of earlier versions keep
  the legacy one-shot request shape on the same job type.
* A retried command job runs the command again. The sandbox is the same, so the effects of the first run stay. The job
  timeout of the sandbox element has to be longer than the maximum command timeout plus the file transfers. A job that
  times out is a retried job.
* A sandbox that outlives its session lifetime ends in the middle of an agent run. The agent run needs a session timeout
  that covers it.
* An agent with two sandbox elements raises an incident at start. A second call with a command in one turn gets an error
  result. Thus the model sends such calls one at a time. Calls without a command can run in parallel.
* After a timeout, the model sees no output. A command that can run long has to write its results to files. It has to
  list them as outputs. The tool description says this.
* A new request key after `SANDBOX_GONE` gives an empty sandbox. The model has to rebuild its files.
* An interrupting event can cancel a call that creates a sandbox. This can leave a session that the state never records.
  A later call under the same key gets the session back. If the agent ends first, the terminate step misses the session.
  The session then runs until its lifetime ends.
* The agent stores its sandbox state under the key `sandbox` in the agent context properties. The handle is at
  `agent.context.properties.sandbox.handle` in the response of the agent. Process developers read this path in a terminate
  step. Thus both are a public format of persisted state. A later change of either needs a gate or an entry in the
  breaking changes.
* A sandbox needs the `documents` feature of the agent, because the input files are document parameters
  ([ADR 018](018-document-flow.md)).

## Follow-up

* **Custom interpreters.** The help text of the template warns about the execution role and the network mode of a custom
  interpreter. The connector does not enforce either. This follow-up closes when the connector checks the network mode and
  the role at the start of a session. It needs a decision on which modes and roles the connector accepts.
* **Token lifetime.** AgentCore documents no window for how long an ended session answers to its client token. A create
  under a used key can come after any pause. The gap is the time between turns. The measurement covers a stop and an
  expiry in one test run. This follow-up closes when a measurement creates a session under the token of a session that
  ended at least 8 hours before. 8 hours is the longest session lifetime. It also closes when AWS documents a window.
* **Output size before read.** The AgentCore call that reports the size of an output before the read is not measured yet.
  This follow-up closes when a measurement shows the size that the listing or a stat in the sandbox reports.
* **Termination with the final response.** This ADR documents a modeled termination step. A later option is that the agent
  ends the sandbox with its final response. This follow-up closes when usage data shows that the modeled step is not enough.
* **Path rejections by AgentCore.** A rejection of a path that the own checks of the connector do not cover raises an
  incident. AgentCore accepts a nested path with a missing parent. It rejects an absolute path, which the connector
  checks first. This follow-up closes when measurements of special-character paths and of very long paths exist, and the
  rejections map to `INVALID_PATH`.
* **Single creation parameter change.** Only a change of the session name and the timeout together was measured to give
  409. This follow-up closes when a measurement shows each change alone and a measurement shows a change of the interpreter
  identifier. For a changed interpreter, the expected outcomes are 404 for a call with a stored handle and 409 for a
  create.
