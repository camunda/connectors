# ADR-0010: Reusable Execution Configurations for Managed Scripts

## Status
Proposed

## Context
[ADR-0008](ADR-0008-managed-script-generic-executor.md) configures one provider per runtime
and shares a generic executor per language across a cluster. This keeps cloud setup out of
process models. However, a SaaS customer who wants scripts to run in their own AWS account or
GCP project must operate a hybrid Connectors runtime and route jobs to it.

We originally wanted script authors to configure nothing. With
[reusable configurations](ADR-0004-configuration-templates-in-element-templates.md), an
administrator can set up an execution environment once. Selecting it in Modeler is a smaller
compromise than asking each author to supply cloud settings or each customer to run a worker.

## Decision
Let the SaaS Connectors runtime provision and invoke generic executors in the customer's
cloud account. Keep the existing Managed Script task, job type, linked script and input/output
contract. The script runs in the customer's account, not in the Connectors runtime.

The customer sets up cloud permissions. The same settings are available in a reusable
execution configuration or directly on the task:

- **AWS Lambda:** region, deployment prefix, access key ID and secret access key for the
  deployer, and the Lambda execution role ARN.
- **Google Cloud Run functions:** project, region, deployment prefix, deployer service account
  JSON key, and the build and function service account identities.

On Self-Managed and hybrid runtimes only, authors can explicitly select the AWS default
credentials chain or Google Application Default Credentials (ADC) instead of supplying keys.
ADC can impersonate a deployer service account. The SaaS runtime rejects both default modes
before loading credentials, even when the request does not come from Modeler.

Use secret references for sensitive values. Read the GCP key as JSON in memory; neither
provider requires a file upload or a credential file mounted on the runtime.

Follow the [standard connector chooser pattern](../credentials-in-element-templates.md).
Modeler shows the picker first. For a one-off task, leave it empty and enter the settings
inline. Selecting a configuration hides those fields and binds the configuration as one
object. To deploy in another region, select a different execution environment.
Keep the provider, region, credentials, roles, project and deployment prefix together: they describe
the resources the deployer is authorized to manage. Keep both forms of configuration
separate from script input. Never forward deployment credentials to the script.

Require a reusable configuration or complete inline settings for cloud execution on SaaS,
Self-Managed and hybrid runtimes alike. Managed Scripts is still in alpha, so we choose one
configuration model over preserving the runtime default from ADR-0008. Do not read cloud
settings from runtime environment variables or fall back to the cloud SDK's default credential
chain implicitly. Missing, invalid or unauthorized settings fail the job.

Operators still control feature enablement, concurrency and execution limits. The local
provider remains restricted to trusted development and is not selectable from Modeler.

Resolve the provider per job and provision the requested language on first use. Reuse executors
by cluster and effective execution settings, including the resolved region, not by task or script.
Isolate resource names and readiness state across environments, even in the same account. Scope cached
clients to the tenant and effective credentials so rotation cannot keep an old identity in use.
Retain the wrapper verification and versioning rules from ADR-0008.

For these cloud environments, replace ADR-0008's wait on the worker with a delayed job retry.
While the executor is being provisioned or recreated, return `PROVISIONING_PENDING` with
unchanged retries. Other connectors can then use the same worker thread. Keep provisioning
in the background and report terminal failures even if the job returns after the backoff.
Providers configured at runtime retain ADR-0008's bounded wait.

## Consequences

### Positive
- SaaS customers can run scripts in their own cloud without a hybrid runtime or custom job type.
- Administrators manage credentials and execution settings centrally. Process authors can reuse
  an environment across processes without copying those settings into BPMN.

### Negative
- Existing alpha processes that rely on runtime cloud settings must be updated and redeployed.
  Customers using workload identity must explicitly choose the corresponding authentication mode.
- Customers still provision IAM permissions, pay for execution and own cleanup of obsolete
  functions and logs. SaaS Controller cleanup cannot assume access to customer accounts,
  especially after a configuration is deleted.
- First use can incur provisioning latency plus the delay until the next job retry. Each
  additional environment consumes cloud quota
  and requires independent readiness tracking, bounded client caching and credential rotation.
- The SaaS runtime must handle customer deployment credentials. Unlike a single provider chosen
  at startup, it must isolate failures and permissions across configurations.
