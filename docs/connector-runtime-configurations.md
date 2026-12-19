# Connector Runtime Configurations

This page lists configuration properties you have to include to successfully connect a local Connector runtime to
the mandatory external services (Zeebe, Operate, etc.).

Overwrite the content of the `application.properties` file with the specific configuration.

> **Note:** The values below are examples only. Replace them with your own cluster-specific values, and never commit
> real client IDs or client secrets to this repository.

## Managed scripts

The managed-script connector (`connectors/managed-script`, part of the default bundle) is optional
and disabled by default on Self-Managed and hybrid runtimes. The SaaS bundle enables it.
When enabled, the runtime serves
`io.camunda:managed-script:1` jobs like any outbound connector: the connector fetches the script
linked to the task and sends it, with its input, to the generic executor of its language through a
managed-code provider. See [ADR-0010](adr/ADR-0010-managed-script-execution-configurations.md).

**Migrating from alpha:** remove `managed-code.provider=aws` or `gcp` and the runtime cloud
settings. Update to template version 2, select a reusable execution environment or enter
the settings inline, and redeploy. A reusable environment fixes the deployment region.
Use a separate environment for each region. Use secret references for keys. There is no implicit credential fallback.
Only Self-Managed and hybrid runtimes allow explicit selection of the SDK default credentials.

The element template `managed-script-connector.json`, generated in
`connectors/managed-script/element-templates`, applies to a Service Task. It
links the `.py` or `.js` script with `zeebe:linkedResource` (`latest` binding by default) and
builds the script input with one FEEL expression, mapped to the `scriptInput` variable, for example
`={a: order.amount, b: tax}`. The runtime passes only that input to the script, not the
deployment credentials. The language follows the file extension only. Dependencies are not
supported: a task that links a `dependencies` resource fails with `UNSUPPORTED_DEPENDENCIES`.

The runtime reads the script through the resource API of the Orchestration Cluster, so the client
of the runtime needs the `READ` permission on the `RESOURCE` resource type. The default
`connectors` role grants it in versions that include camunda/camunda#68190; otherwise, and for a
custom role, grant it explicitly, for example an authorization of the role on `RESOURCE` with
resource ID `*` and permission `READ`. Without it, the job fails with `PLATFORM_REJECTED` and an
incident that names the permission; resolve the incident once it is granted. A runtime whose
client is not authenticated gets an incident that says so.

```properties
camunda.connector.managed-code.enabled=true
camunda.connector.managed-code.execution-timeout=30s
camunda.connector.managed-code.provisioning-timeout=2m
camunda.connector.managed-code.grant-propagation-window=2m
camunda.connector.managed-code.provisioning-retry-backoff=10s
# Optional caps, unset by default
camunda.connector.managed-code.max-jobs-active=<jobs>
camunda.connector.managed-code.max-concurrent-scripts-per-tenant=<scripts>
```

- Leave `provider` unset for cloud execution. It remains available for trusted local development
  and custom fixed providers.
- Set **Deployment prefix** in the execution environment. Start with a lowercase letter and use
  at most 35 lowercase letters, digits and hyphens. The runtime appends 12 hex characters identifying
  the tenant and deployment settings, a hyphen, `py-` or `js-` and 12 characters of the wrapper digest.
  Changing deployment settings can create new functions; rotating keys alone does not. In a cloud account
  shared by several clusters, use prefixes of one fixed length that are not prefixes of each other,
  such as `ce-` followed by 24 hexadecimal characters and `-`.
- `execution-timeout` is the deadline of a script, enforced by the executor, which reports
  `TIMEOUT`.
- The first job for a language in each cloud environment starts provisioning in the background.
  While provisioning or recovering a missing executor, the job releases the worker immediately
  with `PROVISIONING_PENDING` and unchanged retries. It runs again after `provisioning-retry-backoff`.
  A ready executor needs no additional retry. Only a provider configured at runtime waits on
  the worker for up to `provisioning-timeout`. A transient provisioning failure is tried
  again with a backoff that doubles up to 1 minute. When it has lasted longer than twice
  `provisioning-timeout`, waiting jobs fail with it and consume their retries, so that a lasting
  failure ends in an incident. A permanent failure fails waiting jobs without retries, and the
  next job after `provisioning-retry-backoff` can try again once the failure has been reported.
- `grant-propagation-window` is how long after the first attempt of the runtime a permission denial
  is taken for the grants of a new cluster that still propagate (IAM grants took 66 to 98 seconds,
  measured once): it is tried again, and waiting jobs fail with `PROVISIONING_PENDING`. After the
  window, a denial is permanent (`PLATFORM_REJECTED`). `0s` turns it off.
- `provisioning-retry-backoff` is the backoff of a job that failed because of the platform and
  keeps its retries (`PROVISIONING_PENDING`, `CONCURRENCY_LIMITED`, `PLATFORM_INTERRUPTED`, and
  `PLATFORM_THROTTLED` until it lasts), whatever the task's `retryBackoff` header says. A failure
  that consumes a retry uses the task's `retryBackoff`.
- Each runtime caches up to 32 cloud environments. A newly provisioned executor keeps its
  environment in the cache until the first job claims it or twice `provisioning-retry-backoff`
  has elapsed. If all slots are busy or reserved, jobs for new environments retry with
  `CONCURRENCY_LIMITED` without consuming a retry.
- `max-jobs-active` is the most managed-script jobs a worker holds at once, hence the most scripts
  it runs at once. Jobs beyond it stay with the broker, their retries untouched, until a slot frees
  up. Unset, the worker takes `camunda.client.worker.defaults.max-jobs-active` (32 by default), as
  any connector does. It wins over `camunda.client.worker.defaults`, and an override of the job
  type in `camunda.client.worker.override` wins over it. The cap applies to each worker: one per
  physical tenant, on each runtime instance. The scripts of a cluster that run at once are at most
  this cap times its physical tenants times the runtime instances.
- `max-concurrent-scripts-per-tenant` is the most scripts of one tenant, within its physical tenant,
  that a runtime instance runs at once, so that one tenant cannot take every slot of `max-jobs-active`. A job beyond it fails
  right away with `CONCURRENCY_LIMITED`, its retries unchanged, and is tried again after
  `provisioning-retry-backoff`; it does not wait in the worker, where it would hold a slot that
  other tenants need. Unset, a tenant has no limit of its own.

#### Concurrency caps

Environments in the same cloud account or project share quotas. Runtime caps apply across
execution environments, while cloud caps apply per function:

- In the runtime, `max-jobs-active` bounds the scripts a runtime instance runs, and
  `max-concurrent-scripts-per-tenant` the share of one tenant.
- On GCP, **Maximum instances** bounds concurrent scripts per language and execution environment.
- On AWS, the concurrency of Lambda is shared by every function of the account.
  **Reserved concurrency** bounds the scripts of a language that run at once in the environment, and
  reserves that much of the account for it; without it, the runtime cap is what bounds a cluster.

Keep `max-jobs-active`, times the physical tenants and the runtime instances, at or below the provider's cap, so that the
provider does not throttle. A call the provider throttles anyway (Lambda `TooManyRequests`, HTTP
429) fails with `PLATFORM_THROTTLED` and keeps its retries, so that a burst over the cap delays
jobs instead of raising incidents. Once the executor of a language has been throttled for longer
than twice `provisioning-timeout`, with no call answered otherwise in between, throttled jobs
consume their retries, so that a cap too low for the load ends in an incident.

### Local provider

The `local` provider, part of `connectors/managed-script`, runs scripts on the host of the runtime,
with the interpreter installed there: Node.js 20 or later for `.js` scripts, Python 3.10 or later
(`python3`) for `.py` scripts. It is for **trusted development only and is not a sandbox**: a script
runs with the permissions of the user of the runtime, so use it to try a script without a cloud
account, not in production. It logs a warning at startup. Windows is not supported.

```properties
camunda.connector.managed-code.enabled=true
camunda.connector.managed-code.provider=local
camunda.connector.managed-code.local.directory=/home/me/.camunda/managed-script
```

- `local.directory` is where the provider writes the wrapper files, in a directory named after their
  digest (such as `js-0123456789ab`), and creates the temporary directories of the calls. It is
  private to the user of the runtime: when it prepares a language, the provider refuses a directory
  or wrapper file that is a link, belongs to another user or can be written by others, because the
  files in it are run. It does not check the parent directories: choose a directory whose parents
  other users cannot write to either, or that only the user of the runtime can enter. The default is
  `.camunda/managed-script` in the user's home directory. If a file there does not match the wrapper
  of this runtime, the provider refuses to start the language instead of running it: remove the
  directory.
- What a script writes with `console` or `print`, up to 4 KB per call, is logged at `INFO` by the
  logger `io.camunda.connector.managedscript.local.script`, apart from the provider's own logs, so
  that you can route or silence it. It is not part of the result or of an incident.
- A language needs only its own interpreter. The provider finds `node` and `python3` on the `PATH`
  and starts the real interpreter behind a version-manager shim such as asdf's, which only works from
  the directory it was set up for. A host with only Node.js runs `.js` scripts, and a `.py` script
  fails with a message saying that Python 3.10 or later was not found, until you install it: the
  first job after `provisioning-retry-backoff` looks again, so the runtime does not need a restart.
- A script gets 256 MB, since it shares the host with the runtime. See
  [the memory of a script](#the-memory-of-a-script).

### AWS Lambda provider

The `aws` provider, in `connectors/managed-script-aws`, runs scripts through one zip Lambda function
per language and execution environment: `python3.13` for `.py` scripts and `nodejs22.x` for `.js`
scripts. Choose AWS Lambda, specify the region, deployment prefix and execution role ARN,
and supply the deployer's access key ID and secret access key or select default credentials.

- When an executor is
  absent, the provider creates its log group, `/aws/lambda/<function name>`, with the retention
  first, then the function, and waits until it is active. Concurrent runtime instances converge: one
  creation wins, the others adopt the function.
- The function timeout is `execution-timeout` plus 5 seconds, so that the wrapper reports `TIMEOUT`
  before Lambda stops it. Lambda functions run for at most 900 seconds, so the job fails when
  `execution-timeout` is above 895 seconds.
- Memory, function timeout and execution role are compared whenever the provider makes an executor
  ready, and updated in place (`UpdateFunctionConfiguration`) to correct drift.
- Each time it makes an executor ready, before any update, the provider checks that the function
  runs its wrapper and nothing else. That means the `CodeSha256` of its package, no layers, no
  environment variables, and its own handler and runtime. Otherwise, the executor is refused and
  never called, and jobs fail with `PLATFORM_REJECTED`, which names the field that differs. This
  stops someone who can create or configure functions under the prefix from receiving the scripts,
  their input and secrets. Find out how the function was changed, then delete it: the runtime
  creates it again. The check reads nothing beyond `GetFunction`, so it needs no extra permission.
  It is not repeated on each call.
- **Reserved concurrency** reserves concurrency for each executor (`PutFunctionConcurrency`): it
  bounds the scripts of a language that run at once in the cluster, and guarantees them that much
  of the account's concurrency, which every function of the account shares. It is compared whenever
  the provider makes an executor ready, and set again when it differs. Unset, no concurrency is
  reserved, and a reservation made earlier is removed (`DeleteFunctionConcurrency`). Lambda keeps
  at least 100 executions of the account unreserved: a reservation that would go below fails with
  `PLATFORM_REJECTED`, and the message says so. A call beyond the reservation is throttled, see
  [Concurrency caps](#concurrency-caps). A new wrapper version creates new executors, and the old
  ones keep their reservation until they are deleted: leave room in the account for both, or the
  new executors fail with `PLATFORM_REJECTED`.
- The region is required. Memory is between 128 and 10240 MB (default 512).
- **Memory (MB)** sizes the scripts: the wrapper reads the memory of the function from Lambda and
  gives a script all of it but for what the wrapper and the interpreter need. See
  [the memory of a script](#the-memory-of-a-script).
  **Log retention (days)** is a value that CloudWatch Logs accepts, such as 7, 14, 30 or 90
  (default 30).
- If selected, the default chain of the AWS SDK checks environment variables, a web-identity
  token file (`AWS_WEB_IDENTITY_TOKEN_FILE` and `AWS_ROLE_ARN`, as set by IRSA on EKS), the profile
  files, then the container or instance metadata. The provider works without the metadata server.
  - The chain takes the first source that it finds: access keys in the environment win over a
    web-identity token file, and nothing says so in the log.
  - When the web-identity exchange fails, the chain goes on to the metadata server. On EKS, require
    IMDSv2 (`HttpTokens=required`) with a hop limit of 1 on the nodes, so that a broken trust does
    not let a pod run as the node role. The hop limit does not protect a pod with
    `hostNetwork: true`, which reaches the metadata server without the extra hop. Where the runtime
    must never fall back to the node role, disable the metadata credentials of the SDK in the
    runtime, with the environment variable `AWS_EC2_METADATA_DISABLED=true` or the JVM property
    `aws.disableEc2Metadata=true`, or block `169.254.169.254` with a network policy. Without the
    metadata server, the region of STS can no longer come from the instance metadata.
  - STS, which exchanges the web-identity token, takes its region from the region chain of the AWS
    SDK, not from the task's region: the JVM property `aws.region`, which
    wins over the environment variable `AWS_REGION`, then the `region` of the profile files, then
    the instance metadata. When none of them gives a region, the SDK uses the global endpoint
    `sts.amazonaws.com`: set `AWS_REGION` where that endpoint is blocked.
- A script is invoked synchronously, never retried by the SDK, so that it runs at most once per job
  attempt. A request above 6 MB, the script and its input as JSON, fails with `RESOURCE_LIMIT`
  before any call. A throttled invocation fails with `PLATFORM_THROTTLED`, a service error or a
  connection that could not be made with `PLATFORM_UNAVAILABLE`. A Lambda function error, such as
  the function timeout or memory, a connection lost after the request was sent, and a response
  outside the contract fail with `PLATFORM_EXECUTION_FAILED`: the script may have run. A call
  cut because the runtime stops fails with `PLATFORM_INTERRUPTED` and keeps its retries, as with
  the other providers: Lambda still runs the script to its end, so it may run again.
- A denied call, while making the executors ready or invoking them, is retried as long as the grants
  of a new cluster may still be propagating, and then fails with `PLATFORM_REJECTED`. So are
  credentials that no source of the chain can provide, such as a web-identity exchange that STS
  denies, a token for another audience or a missing token file: the message names the failure of
  the web-identity token first. The same goes for a token file that becomes missing or unreadable
  after the credentials resolved, when they are refreshed. Once the credentials have resolved, a
  refresh that cannot reach STS or the metadata server fails with `PLATFORM_UNAVAILABLE`.
- The runtime never deletes an executor or its log group. After an upgrade of the wrapper, delete
  the functions and log groups under the prefix that no runtime instance uses any more, as
  described in [Deleting executors that are no longer in use](#deleting-executors-that-are-no-longer-in-use).

The **execution role** is attached to the executors, which run customer code: it must grant
nothing but writing to their log groups, since a script can read the memory of the wrapper during
its call. Its trust policy lets `lambda.amazonaws.com` assume it, and its permissions are:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["logs:CreateLogStream", "logs:PutLogEvents"],
      "Resource": "arn:aws:logs:<region>:<account>:log-group:/aws/lambda/<prefix>*:*"
    }
  ]
}
```

The **deployer** needs this minimal policy, limited to the prefix of its cluster:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": [
        "lambda:CreateFunction",
        "lambda:GetFunction",
        "lambda:UpdateFunctionConfiguration",
        "lambda:InvokeFunction",
        "lambda:TagResource",
        "lambda:PutFunctionConcurrency",
        "lambda:DeleteFunctionConcurrency"
      ],
      "Resource": "arn:aws:lambda:<region>:<account>:function:<prefix>*"
    },
    {
      "Effect": "Allow",
      "Action": ["logs:CreateLogGroup", "logs:PutRetentionPolicy"],
      "Resource": "arn:aws:logs:<region>:<account>:log-group:/aws/lambda/<prefix>*"
    },
    {
      "Effect": "Allow",
      "Action": "iam:PassRole",
      "Resource": "<execution role ARN>",
      "Condition": { "StringEquals": { "iam:PassedToService": "lambda.amazonaws.com" } }
    }
  ]
}
```

`lambda:PutFunctionConcurrency` is needed only with **Reserved concurrency**.
`lambda:DeleteFunctionConcurrency` is needed whenever an executor holds a reservation while
**Reserved concurrency** is unset: keep it after unsetting the property, or after reserving
concurrency on an executor by other means, or the executor does not become ready. `GetFunction`
returns the reservation, so reading it needs no other permission.

### Google Cloud Run functions provider

The `gcp` provider, in `connectors/managed-script-gcp`, runs scripts through one Cloud Run function
(Cloud Functions v2 API) per language and execution environment: `python313` for `.py` scripts
and `nodejs22` for `.js` scripts. Choose Google Cloud Run, specify the project, region,
deployment prefix, function and build service accounts. Supply the deployer's service account
JSON key as a secret (no mounted file required) or select Application Default Credentials.

- When an executor is
  absent, the provider uploads its source through an upload URL of the location, creates the
  function and waits until it is built and active, which takes a few minutes. Concurrent runtime
  instances converge: one creation wins, the others wait for the function. An existing executor is
  adopted without uploading its source again.
- A function serves one request at a time (request concurrency 1): after each call, the wrapper
  kills every process it did not start with, which would kill a concurrent script.
  **Maximum instances** is therefore the most scripts of a language that run at once (default
  1000, the most Cloud Run allows without a quota increase). A call beyond it usually fails with
  `PLATFORM_THROTTLED`, but under a burst, such as on a new revision, Cloud Run may answer it with
  HTTP 500 instead, which fails with `PLATFORM_EXECUTION_FAILED` and no retry: a 500 cannot be told
  apart from an instance that died during its script, which must not run again. Set it above the
  number of scripts of a language that run at once. It also bounds what the executors of a cluster
  can cost at once.
- The function timeout is `execution-timeout` plus 5 seconds, so that the wrapper reports `TIMEOUT`
  before Cloud Run stops it, and is passed to the wrapper in `EXECUTOR_FUNCTION_TIMEOUT_MS`. HTTP
  functions run for at most 3600 seconds, so the job fails when `execution-timeout` is above 3595
  seconds.
- Memory, function timeout, `max-instance-count`, function service account, request concurrency and
  all traffic on the latest revision are compared whenever the provider makes an executor ready,
  and updated in place, as a new revision of the same function, to correct drift.
- Each time it makes an executor ready, the provider downloads the deployed source of the function
  and checks that it is, byte for byte, the archive of its wrapper that the runtime uploads.
  Otherwise, the executor is refused and never called, and jobs fail with `PLATFORM_REJECTED`. This stops someone who can update functions
  under the prefix from receiving the scripts, their input and secrets. Find out how the function
  was changed, then delete it: the runtime creates it again. The check needs
  `cloudfunctions.functions.sourceCodeGet`, which `roles/cloudfunctions.developer` includes. It is
  not repeated on each call, and it does not cover the function's environment variables or a
  change made directly on the underlying Cloud Run service.
- **Project ID** and **Region** locate the executors. **Memory (MB)** is between 128 and
  32768 (default 512).
- **Memory (MB)** sizes the scripts: it is passed to the wrapper in `EXECUTOR_MEMORY_MB`, and the
  wrapper gives a script all of it but for what the wrapper and the interpreter need. See
  [the memory of a script](#the-memory-of-a-script). The file system of a Cloud Run instance is in
  memory: what a script writes to its directory takes from the same memory, outside the script's
  limit, until the call ends.
- **Function service account** is required: without it, Cloud Run would run the executors as the
  default compute service account, which often has Editor on the project.
- **Build service account** is required for the same reason. The provider uploads the source of
  an executor, and Cloud Build builds its image as this account, by default the compute service
  account, which the identity of the runtime would then need to act as.
- If selected, Application Default Credentials check the file named by
  `GOOGLE_APPLICATION_CREDENTIALS` (a service account key, or a workload identity federation
  configuration), the gcloud credentials, then the metadata server. The provider works without the
  metadata server.
- The deployer creates the executors and calls them. With
  **Deployer service account**, the application default credentials impersonate that service
  account, which does both instead. The identity must mint ID tokens: a service account key or the
  metadata server can, a workload identity federation configuration or a gcloud user login cannot,
  so the job fails without a deployer service account for them.
- A script is posted to the `run.app` URL of its executor with an ID token of the identity, carrying
  its email, and never sent again, so that it runs at most once per job attempt. A request above
  32 MB, the script and its input as JSON, fails with `RESOURCE_LIMIT` before any call. A call
  rejected with HTTP 429 fails with `PLATFORM_THROTTLED`, with 502 or 503 with
  `PLATFORM_UNAVAILABLE`, and with 500 or 504, such as the function timeout or memory, with
  `PLATFORM_EXECUTION_FAILED`. A connection lost after the request was sent also fails with
  `PLATFORM_EXECUTION_FAILED`, since the script may have run.
- A denied call (HTTP 401 or 403, or a denied ID token), while making the executors ready or
  invoking them, is retried as long as the grants of a new cluster may still be propagating, and
  then fails with `PLATFORM_REJECTED`.
- The runtime never deletes an executor. After an upgrade of the wrapper, delete the functions under
  the prefix that no runtime instance uses any more, as described in
  [Deleting executors that are no longer in use](#deleting-executors-that-are-no-longer-in-use). A function whose build failed stays failed:
  delete it, and the next job creates it again.

The project needs the Cloud Functions, Cloud Run, Cloud Build, Artifact Registry and IAM Service
Account Credentials APIs enabled.

The **function service account** runs customer code: grant it **no role**, since a script can read
the memory of the wrapper during its call. Cloud Run collects the logs of the executors without one.

The **build service account** builds the images of the executors. It needs
`roles/logging.logWriter`, `roles/artifactregistry.writer` and `roles/storage.objectViewer` on the
project, to write the build logs, push the image to the `gcf-artifacts` repository and read the
uploaded source.

The **deployer** needs these
grants, limited to the prefix of its cluster, with `<location>` standing for
`projects/<project>/locations/<region>`. They are the ones the shared-project isolation tests of the
executor design proved together:

| Grant | Scope | Why |
|---|---|---|
| `roles/cloudfunctions.developer` | project, condition `resource.name.startsWith("<location>/functions/<prefix>")` | create, read and update its own executors, and read their source to check it (`cloudfunctions.functions.sourceCodeGet`) |
| `roles/cloudfunctions.developer` | project, condition `resource.name.startsWith("<location>/operations/")` | poll the operations of a creation or update |
| A custom role with only `cloudfunctions.functions.generateUploadUrl` | project, condition `resource.name == "<location>"` | upload the source: the upload URL is requested on the location, where the developer role would list the functions of every cluster |
| `roles/iam.serviceAccountUser` | the function service account only | run the executors as it |
| `roles/iam.serviceAccountUser` | the build service account only | build the executors as it |
| `roles/run.invoker` | project, condition `request.host.startsWith("<prefix>")` | call its own executors through their `run.app` host; a condition on the service name has no effect |

It needs no Cloud Build, Artifact Registry, Cloud Storage or Cloud Run admin access: builds push
their images under the identity of the service. With **Deployer service account**, the identity of
the runtime needs nothing but `roles/iam.serviceAccountTokenCreator` on the deployer service
account, to get its access and ID tokens. The invoker and impersonation grants took 66 to 91
seconds to apply, measured once: within the default `grant-propagation-window`.

With **workload identity federation**, outside GCP or without the metadata server, point
`GOOGLE_APPLICATION_CREDENTIALS` at a credential configuration that reads the token of the platform
from a file, generated without service account impersonation:

```shell
gcloud iam workload-identity-pools create-cred-config \
  projects/<project number>/locations/global/workloadIdentityPools/<pool>/providers/<provider> \
  --credential-source-file=/var/run/secrets/tokens/gcp-token \
  --output-file=/etc/camunda/gcp-credentials.json
```

Set **Deployer service account**, and grant the federated principal, such as
`principal://iam.googleapis.com/projects/<project number>/locations/global/workloadIdentityPools/<pool>/subject/<subject>`,
`roles/iam.serviceAccountTokenCreator` on the deployer service account.

The job timeout of a managed-script task must cover `execution-timeout` plus a few seconds for
the call. For a provider configured at runtime, also allow for `provisioning-timeout`.
This prevents a script still running from having its job activated
again. The job worker's default job timeout (5 minutes, `camunda.client.worker.defaults.timeout`)
covers the defaults; set the job timeout of the task when you raise either.

Each failure has an error code, and the code decides what happens to the job's retries
(ADR-0008):

- no retries left, so an incident: script errors, timeouts, limits, invalid jobs or results, and
  permanent platform failures (`PLATFORM_REJECTED`, `PLATFORM_EXECUTION_FAILED`);
- one retry consumed, using the task's `retryBackoff` header: transient platform failures
  (`PLATFORM_THROTTLED`, `PLATFORM_UNAVAILABLE`, `PLATFORM_ERROR`) and a missing executor
  (`DEPLOYMENT_MISSING`);
- retries unchanged, after `provisioning-retry-backoff`: `PROVISIONING_PENDING` and
  `PLATFORM_INTERRUPTED`.

The incident shows the error message, and the script's stack trace when the script raised the
failure. Both also reach the runtime's error log, so a script must not let a sensitive value reach
an exception message. Secrets in the script input are resolved as for any connector.

### The memory of a script

The wrapper runs each script in a child process with a memory limit. A script that goes over it
fails with `RESOURCE_LIMIT`, and the wrapper survives to answer and clean up. Without the limit,
the platform would stop the whole instance for its memory, and the job would fail with
`PLATFORM_EXECUTION_FAILED`.

On AWS and GCP, the limit comes from the memory of the executor (**Memory (MB)**),
less what the wrapper and the interpreter need besides the script:

| Language | Limit | At 128 MB | At 512 MB | At 1024 MB |
|---|---|---|---|---|
| Python | `memory-mb` − 128 MB of address space (`RLIMIT_AS`), at least 64 MB | 64 MB | 384 MB | 896 MB |
| JavaScript | 80% of `memory-mb` − 64 MB of V8 heap (`--max-old-space-size`) | 38 MB | 345 MB | 755 MB |

The V8 heap leaves out the young generation and the memory the collector needs, which grow with the
heap: the share keeps them within the function. Memory a JavaScript script holds outside the heap,
such as large `Buffer`s, is not limited. A function of 128 MB leaves room for small scripts only.
Raise `memory-mb` for a script that needs more.

The `local` provider gives a script 256 MB, whatever the host has.

### Deleting executors that are no longer in use

The runtime never deletes an executor: executors are shared by every instance of a cluster, and an
instance cannot know whether it is the last one that calls them. A runtime only calls the
executors of its own wrapper, so after an upgrade that changes the wrapper, the executors of the
previous release stay until you delete them. This also applies to changes of deployment settings
and deleted configurations, including on SaaS. The `managedcode` actuator endpoint reports
fixed providers only. A cache of recently used environments is not an inventory of deployed tasks.

1. Identify retired environments and wrapper versions. Confirm no deployed process, running
   instance or other runtime still needs the resources. When in doubt, keep them.
2. List the functions under the prefix:
   - AWS: `aws lambda list-functions --query "Functions[?starts_with(FunctionName, '<prefix>')].FunctionName"`
   - GCP: `gcloud functions list --v2 --regions=<region> --filter="name ~ /functions/<prefix>" --format="value(name.basename())"`
3. Delete only the retired functions:
   - AWS: `aws lambda delete-function --function-name <name>`, then its log group,
     `aws logs delete-log-group --log-group-name /aws/lambda/<name>`.
   - GCP: `gcloud functions delete <name> --region=<region>`.

The identity that deletes needs list and delete rights on the functions, which the deployer
does not need. When a cluster is removed, delete every function under its exclusive prefix and, on
AWS, their log groups.

## Connect to INT SaaS from a local connector runtime

```properties
# API credentials
zeebe.client.cloud.region=bru-2
zeebe.client.cloud.clusterId=<your-cluster-id>
zeebe.client.cloud.clientId=<your-client-id>
zeebe.client.cloud.clientSecret=<your-client-secret>

# zeebe config
zeebe.client.cloud.base-url=zeebe.ultrawombat.com
zeebe.client.cloud.auth-url=https://login.cloud.ultrawombat.com/oauth/token

# operate config
operate.client.enabled=true
camunda.operate.client.url=https://bru-2.operate.ultrawombat.com/<your-cluster-id>
camunda.operate.client.authUrl=https://login.cloud.ultrawombat.com/oauth/token
camunda.operate.client.baseUrl=operate.ultrawombat.com

# inbound config
camunda.connector.webhook.enabled=true
camunda.connector.polling.enabled=true
camunda.connector.polling.interval=5000

# Secret config
camunda.connector.secretprovider.console.enabled=true
camunda.connector.secretprovider.console.endpoint=https://cluster-api.cloud.ultrawombat.com/secrets
camunda.connector.secretprovider.console.audience=secrets.ultrawombat.com
```

## Connect to DEV SaaS from a local connector runtime

```properties
# API credentials
zeebe.client.cloud.region=lpp-1
zeebe.client.cloud.clusterId=<your-cluster-id>
zeebe.client.cloud.clientId=<your-client-id>
zeebe.client.cloud.clientSecret=<your-client-secret>

# zeebe config
zeebe.client.cloud.base-url=<your-cluster-id>.lpp-1.zeebe.dev.ultrawombat.com:443
zeebe.client.cloud.auth-url=https://login.cloud.dev.ultrawombat.com/oauth/token

# operate config
operate.client.enabled=true
camunda.operate.client.url=https://lpp-1.operate.dev.ultrawombat.com/<your-cluster-id>
camunda.operate.client.authUrl=https://login.cloud.dev.ultrawombat.com/oauth/token
camunda.operate.client.baseUrl=operate.dev.ultrawombat.com

# inbound config
camunda.connector.webhook.enabled=true
camunda.connector.polling.enabled=true
camunda.connector.polling.interval=5000

# Secret config
camunda.connector.secretprovider.console.enabled=true
camunda.connector.secretprovider.console.endpoint=https://cluster-api.cloud.dev.ultrawombat.com/secrets
camunda.connector.secretprovider.console.audience=secrets.dev.ultrawombat.com
```

## Connect to PROD SaaS from a local connector runtime

```properties
# API credentials
zeebe.client.cloud.region=bru-2
zeebe.client.cloud.clusterId=<your-cluster-id>
zeebe.client.cloud.clientId=<your-client-id>
zeebe.client.cloud.clientSecret=<your-client-secret>

# operate config
operate.client.enabled=true

# inbound config
camunda.connector.webhook.enabled=true
camunda.connector.polling.enabled=true
camunda.connector.polling.interval=5000
```
