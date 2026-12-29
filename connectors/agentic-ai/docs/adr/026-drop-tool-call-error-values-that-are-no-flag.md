# Drop tool call error values that are no flag

* Deciders: Agentic AI Team
* Date: Dec 11, 2026

## Status

**Accepted**. Partly supersedes [ADR 023](023-flag-failed-tool-call-results.md) (D1, the reading of non-boolean values).

## Context and Problem Statement

[ADR 023](023-flag-failed-tool-call-results.md) gave the top-level key `toolCallError` of a tool call result to a boolean
record component. The key was free data before: 8.10 kept any value of it in `properties`. ADR 023 made a value that
Jackson cannot read as a boolean fail the load of the result.

A load fails in two places. A process tool result whose output mapping sets the key to a string such as `"boom"` or to an
object fails the job, and a running instance keeps failing until it runs a process version without that mapping. A
conversation that 8.10 stored with such a value fails each time the agent loads it, and renaming the key in the output
mapping does not repair the stored state. The failure is out of proportion to the cause: the value is data that the agent
never needed to reject.

State that 8.10 stored has a second problem: a value that reads as a flag, such as `true` or `1`, was data there, because
8.10 had no flag. Read with the rule of ADR 023, it flags a result that no runtime flagged.

The key needs a reading rule that keeps each value that reads as a flag today, that does not fail on any other value, and
that does not turn data stored by 8.10 into a flag.

## Decision Drivers

* **No failure for data**: a value that is no flag does not fail the job or the load.
* **No change for a flag**: a value that reads as a flag after ADR 023 reads the same way in a new result.
* **No flag from 8.10 data**: a result that 8.10 stored is never flagged.
* **One meaning per key**: the key `toolCallError` of a stored result is the flag, so a later load reads it the same way.

## Considered Options

1. Keep failing the load of a non-boolean value, with a clear message.
2. Keep a non-boolean value in `properties` under the key `toolCallError`, as 8.10 did.
3. Drop a value that is no flag, with a debug log, and drop the key of a result that 8.10 stored.

## Decision Outcome

Chosen option: **Option 3, drop the value**, because it is the only option that loads every value and gives the key one
meaning in stored state.

Option 1 keeps the failure of a stored conversation and of every later job of a running instance, and a clear message does
not load the state. Option 2 keeps the value under the key that the flag uses. A kept value that reads as a flag, such as
`true` from 8.10 state, is written back under `toolCallError` and flags the result on the next load, so data and flag cannot
both be stored under one key.

The dropped value loses no data that the agent uses. No step of the agent reads the `properties` of a stored result other
than `interrupted`, and neither a provider nor the agent instance history gets them.

### D1: The reading rule

`ToolCallResult` and `ToolCallResultContent` read the key `toolCallError`, from JSON or as an entry of `properties`, as
follows:

* A JSON boolean is the flag.
* An integer is `true` when it is not zero.
* A string is `true` for `true`, `True` or `TRUE` and `false` for `false`, `False` or `FALSE`, after trimming.
* `null` reads as not flagged.
* Any other value is dropped and the result is not flagged. The agent logs it at debug level with the id and name of the result,
  not the value. This includes the empty string, `"null"`, `"1"`, `"yes"`, a decimal number, an object and a list.

No result keeps the key in `properties`, so a result writes the key only as `toolCallError: true`.

### D2: State that 8.10 stored

Each persisted root drops the key `toolCallError` of each stored tool call result, whatever its value, when its version
says that a runtime without the flag wrote it, and logs it at debug level with the id and name of the result:

* The agent context of the in-process store and the Camunda document payload drop it when they migrate from schema
  version 1 to 2. A version 2 root without the flag comes only from an 8.11 alpha, and an upgrade from an alpha is not
  supported.
* The AWS AgentCore store reads its events again on each load and never rewrites them. A blob of tool call results now has
  version 2, and a blob of version 1 drops the key on each load.

## Consequences

* A `toolCallError` value that is no flag loads, in a new process tool result and in state that 8.10 or 8.11 stored. The
  result is unflagged and has no `toolCallError` entry in `properties`.
* A result that 8.10 stored is unflagged, also when its value reads as a flag.
* The load no longer fails on a value that is no flag, so a misspelled flag is reported only by a debug log.
* An 8.10 runtime rejects an AgentCore blob of version 2, as it rejects the agent context of schema version 2.
* The debug log for an AgentCore conversation that 8.10 stored repeats on each load, because the store reads the old blob
  again.

## Follow-up

Both are tracked in [#11392](https://github.com/camunda/connectors/issues/11392).

* **Results that a running 8.10 instance sends.** A process tool result from a running instance whose `outputElement` sets
  the key to a value that reads as a flag is flagged after the upgrade, as ADR 023 D2 decides for any process tool result.
  No version marks the origin of a new result. Closing this needs a per-instance feature that fixes the reading of the key
  when the instance starts.
* **Custom conversation stores.** A custom `ConversationStore` has no version that this decision can read, so a result
  that 8.10 stored there with a value that reads as a flag is flagged. The store can drop the key of state it wrote before
  the upgrade.
