# Keep non-boolean tool call error values

* Deciders: Agentic AI Team
* Date: Dec 10, 2026

## Status

**Accepted**. Partly supersedes [ADR 023](023-flag-failed-tool-call-results.md) (D1, the reading of non-boolean values).

## Context and Problem Statement

[ADR 023](023-flag-failed-tool-call-results.md) gave the top-level key `toolCallError` of a tool call result to a boolean
record component. The key was free data before: 8.10 kept any value of it in `properties`. ADR 023 made a value that
Jackson cannot read as a boolean fail the load of the result.

A load fails in two places. A process tool result whose output mapping sets the key to a string such as `"boom"` or to an
object fails the job. A conversation that 8.10 stored with such a value fails each time the agent loads it, and renaming
the key in the output mapping does not repair the stored state. The failure is out of proportion to the cause: the value
is data that the agent never needed to reject.

The key needs a reading rule that keeps each value that reads as a flag today, and that does not fail on any other
value.

## Decision Drivers

* **Compatible stored state**: a result that 8.10 stored loads. A running process instance keeps its behavior.
* **No failure for data**: a value that is no flag does not fail the job or the load.
* **No change for a flag**: a value that reads as a flag after ADR 023 reads the same way.
* **One key once**: a serialized result never has two `toolCallError` keys.
* **No data loss**: a value that is no flag is not dropped.

## Considered Options

1. Keep failing the load of a non-boolean value, with a clear message.
2. Keep a non-boolean value in `properties` under the key `toolCallError`, as 8.10 did.
3. Drop a non-boolean value.

## Decision Outcome

Chosen option: **Option 2, keep the value in `properties`**, because it restores the 8.10 behavior for every value that is
no flag and changes nothing for a flag.

Option 1 keeps the failure of a stored conversation, and a clear message does not load the state. Option 3 loads the
state but loses data that a later step or a process variable can read.

### D1: The reading rule

`ToolCallResult` and `ToolCallResultContent` read the key `toolCallError` as follows:

* A JSON boolean is the flag.
* An integer is `true` when it is not zero.
* A string is `true` for `true`, `True` or `TRUE` and `false` for `false`, `False` or `FALSE`, after trimming.
* `null` reads as not flagged and stores nothing.
* Any other value is kept in `properties` under `toolCallError` as it is, and the result is not flagged. This includes
  the empty string, `"null"`, `"1"`, `"yes"`, a decimal number, an object and a list.

### D2: Writing the key once

A result that is not flagged writes a kept value back under `toolCallError`. A flagged result writes `toolCallError: true`
and carries no `toolCallError` entry in `properties`, so the key is never written twice. When a flagged result and a
result with a kept value are merged, the flag wins and the kept value is dropped.

## Consequences

* A `toolCallError` value that is no flag loads, in a new process tool result and in state that 8.10 or 8.11 stored.
* A string such as `"1"` or `"yes"` stays data, because it never was a flag in a process that targets 8.10.
* A kept value and a flag cannot both exist on one result. A process that needs both sets the flag.
* The load no longer fails on a non-boolean value, so a misspelled flag is not reported. The result is unflagged.
