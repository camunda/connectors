---
name: test-connector
description: Use when a connector needs to be tested. Makes sure the local connectors runtime is running with the Vault secrets (starting it if not), then deploys and runs the BPMN for the requested test.
---

# Test a connector with real secrets

Never ask for, read or print secret values. Never read the runtime's `/proc/<pid>/environ`. If the runtime is not up, you start it with `scripts/runtime-with-secrets.sh` (step 1); never print or read anything from it except its status lines.

## 0. Look up the connector in the table

Read `docs/how-to-test-a-connector.md` and find the row of the requested connector. Use it as the test plan:

- **Secrets** lists the secret names the test needs. Check them against `.available-secrets.md` in step 2.
- **Notes** tells you which resource to use (table, bucket, repository, test account) and any constraints. Use exactly that resource and never create or touch others.
- **Local service** in the Notes (kafka, rabbitmq, jdbc) means there are no credentials: start the service yourself in Docker (a throwaway container on localhost, removed after the test), point the BPMN at it and skip the Vault secrets. For http, soap, operate, orchestration and webhook, use a local or mock endpoint or the local engine on localhost:8080 and the runtime on 8085.
- **Setup for out-of-the-box testing** is only information: ✅ means a test worked before, so a failure points to an expired secret or a changed resource; ⏳ and 💳 mean the setup is blocked or waiting for billing, so say why from the Notes and stop unless the developer insists. A connector in the sections below the main table (manual steps, blocked by getting access, not set up) follows that section: for manual steps, follow the How to; for the others say why from the Reason and stop unless the developer insists.
- If the connector has no row, say so and work from its element template.

The table is read-only for this skill. Never edit it.

## 1. Make sure the runtime is up

Use `rtk proxy curl` if a hook rewrites curl output. Skip this step for tests that need no secrets and no connector runtime.

- Engine: `curl -s localhost:8080/v2/topology` must answer. If not, the local Camunda distribution must be running without OIDC first. Tell the developer to start it and stop; the script cannot fix this.
- Runtime: `curl -s localhost:8085/actuator/health` must report `UP`. If it does, continue with step 2. Do not use `pgrep` for this, it matches its own shell.
- If the runtime is not running, start it yourself:
  1. Run `scripts/runtime-with-secrets.sh` with Bash `run_in_background: true`. Never read its output file beyond checking for errors like `Missing tool` or `No secrets found`.
  2. Tell the developer once: "Starting the runtime with Vault secrets. Approve the Vault login in the browser." The script opens it and waits for them.
  3. Poll (Monitor with an until-loop, or a short sleep loop) until `.available-secrets.md` is newer than the start time and the runtime answers on `localhost:8085/actuator/health`, for up to about 5 minutes. It takes longer if Maven has to compile. On timeout, ask the developer whether they completed the login.
- A runtime that is already running may lack the secrets (started without the script). If step 3 ends in an incident like `Secret with name '...' is not available`, ask the developer to stop that runtime, start a fresh one as above, cancel the failed instance and run the test once more. Do not loop.

## 2. Build the BPMN

- Use only names listed in `.available-secrets.md`, as `{{secrets.NAME}}`. If a needed secret is missing, tell the developer to add it to Vault and restart the runtime.
- Take the task type and input names from the connector's element template under `connectors/**/element-templates/`.
- Leave `resultVariable` unset and keep `resultExpression` to non-sensitive fields, like a status code. A `resultVariable` stores the whole response next to whatever `resultExpression` selects, and responses can echo credentials. Read only the variables `resultExpression` created.
- The BPMN must open in Camunda Modeler. Always include:
  - the `bpmn`, `bpmndi`, `dc`, `di` and `zeebe` namespaces;
  - a `bpmndi:BPMNDiagram` with a `BPMNShape` (`dc:Bounds`) for every start/end event, task and gateway, and a `BPMNEdge` (two or more `di:waypoint`) for every sequence flow. Without it the Modeler cannot draw the file. Lay elements out left to right with about 50px between them;
  - `bpmn:incoming` and `bpmn:outgoing` on every element for each of its flows, in the order `extensionElements`, `incoming`, `outgoing`;
  - bind each connector task to its template with `zeebe:modelerTemplate` and `zeebe:modelerTemplateVersion` (from the template's `id` and `version`), and set `zeebe:taskDefinition`, `zeebe:ioMapping` inputs and `zeebe:taskHeaders` (`resultVariable`, `resultExpression`, `errorExpression`) as the template defines them.
- Escape XML in attribute values (`"` as `&quot;`, `&` as `&amp;`, `<` as `&lt;`). Before deploying, check that the file parses (`python3 -I -c "import xml.dom.minidom,sys;xml.dom.minidom.parse(sys.argv[1])" file.bpmn`) and that the `bpmndi:BPMNPlane` points at the `bpmn:process` id (`bpmnElement`) and that every start/end event, task, gateway and sequence flow of the process has a shape or edge in the diagram.
- Save the file in the scratchpad. Copy it to `diagrams/` only if asked.
- SageMaker is billed per hour while its endpoint exists, so it is never left running. When SageMaker should be tested, tell the developer to start the endpoint manually and to stop it again afterwards. Do not create or delete endpoints yourself.
- Comprehend uses the `async` mode with a custom classifier that was trained on short product-review sentences with two labels, `POSITIVE` and `NEGATIVE`, for example `POSITIVE,Fantastic service and fast delivery` and `NEGATIVE,Terrible quality and hard to use`. Assert on one of those labels with clearly positive or negative review text, never on other topics. Input and output S3 locations must not overlap, so use `comprehend/input/` for input and `comprehend-output/` for output. The classifier and role ARNs are expected in the secrets list; if they are missing, tell the developer to add them to Vault.

## 3. Deploy and run

Deploy it with `curl -s -X POST localhost:8080/v2/deployments -F "resources=@<file>"`, start it with `POST localhost:8080/v2/process-instances` and `{"processDefinitionId":"<id>"}`, wait about 10 seconds, then check state, incidents and variables with the `/v2/process-instances/search`, `/v2/incidents/search` and `/v2/variables/search` endpoints.

## 4. Report

Say whether the instance completed, any incident message, and the result variables. A variable holding the literal `{{secrets.NAME}}` is correct. Never print a resolved secret value.
