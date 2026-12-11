# Documentation rules

This page covers how to write documents, Javadoc and code comments for the module.

- `AGENTS.md` is the entry point, and each rule lives in a file under `docs/`. Link to the home of a fact and do not restate it.
- Keep each fact in one place: the protocol page and ADR 024 for the sandbox protocol, the Javadoc for the contract of
  a type, [Element templates](element-templates.md) for the template versions.
- Do not copy code into a document. Name the type or member in backticks and write one or two sentences about its
  contract.
- Update, in the same change, each document and each Javadoc that names a method or a value your change alters.
  Search for the name before you finish.
- A Javadoc states the contract: what a method returns for which input, the requirements for its parameters, each
  exception and what causes it, and each side effect. It describes the code as it is and says nothing about a change
  or an intent. Do not write "now", "no longer", "previously", "replaces" or "until", and do not name a PR or an
  issue. Each claim must be true on every path of the same commit.
- Write a code comment only when it states a contract or constraint that the code does not show. Do not narrate.
- Write short sentences in simple English. Use no em dash or en dash.
