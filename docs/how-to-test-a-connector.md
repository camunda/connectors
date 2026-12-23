# How to test a connector

Get the secrets for local testing from [Vault](https://vault.int.camunda.com/ui/vault/secrets-engines/secret/kv/list/products/connectors/local-testing/) or use the `/test-connector` skill with the "LocalConnectorRuntime with secrets" run config.

Setup for out-of-the-box testing: ✅ done, ⏳ blocked, 💳 waiting for billing.

| Connector | Secrets | Notes | Setup for out-of-the-box testing |
|---|---|---|---|
| aws-dynamodb | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_DYNAMODB_TABLE_NAME` | Table to use for testing: [connector-test-table](https://eu-central-1.console.aws.amazon.com/dynamodbv2/home?region=eu-central-1#table?name=connector-test-table) | ✅ |
| aws-s3 | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_S3_BUCKET` | Bucket to use for testing: [connector-aws-s3-test](https://eu-central-1.console.aws.amazon.com/s3/buckets/connector-aws-s3-test?region=eu-central-1&tab=objects) | ✅ |
| aws-sqs | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_SQS_QUEUE_URL` | Queue to use for testing: [connectors-testing](https://eu-central-1.console.aws.amazon.com/sqs/v3/home?region=eu-central-1#/queues/https%3A%2F%2Fsqs.eu-central-1.amazonaws.com%2F613365526843%2Fconnectors-testing) | ✅ |
| aws-sns | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_SNS_TOPIC_ARN` | Topic to use for testing: [connectors-test.fifo](https://eu-central-1.console.aws.amazon.com/sns/v3/home?region=eu-central-1#/topic/arn:aws:sns:eu-central-1:613365526843:connectors-test.fifo). The published message can be read from the subscribed SQS queue. | ✅ |
| aws-eventbridge | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_EVENTBRIDGE_BUS_NAME` | Event bus to use for testing: [test-connectors](https://eu-central-1.console.aws.amazon.com/events/home?region=eu-central-1#/eventbus-v2/test-connectors%2F75e6c51dbnttv06wo0cvzeh7m). | ✅ |
| aws-lambda | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_LAMBDA_FUNCTION_NAME` | Function to use for testing: [connectors-test](https://eu-central-1.console.aws.amazon.com/lambda/home?region=eu-central-1#/functions/connectors-test?tab=code). Simple lambda that just returns "Hello from Lambda!". | ✅ |
| aws-textract | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION` | Doesn't depend on a specific AWS resource. | ✅ |
| aws-bedrock | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION` | Doesn't depend on a specific AWS resource. | ✅ |
| aws-comprehend | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION`, `AWS_S3_BUCKET`, `AWS_COMPREHEND_CLASSIFIER_ARN`, `AWS_COMPREHEND_DATA_ACCESS_ROLE_ARN` | Bucket to use for testing: [connector-aws-s3-test](https://eu-central-1.console.aws.amazon.com/s3/buckets/connector-aws-s3-test?region=eu-central-1&tab=objects). Use async mode with `comprehend/input/` as input and `comprehend-output/` as output (they must not overlap). Classifier: [Comprehend custom classification](https://eu-central-1.console.aws.amazon.com/comprehend/home?region=eu-central-1#classification); it knows only `POSITIVE` and `NEGATIVE` for short product reviews. | ✅ |
| asana | `ASANA_TOKEN` | Test account: camunda.connectors.team@gmail.com. | ✅ |
| box | `BOX_CLIENT_ID`, `BOX_CLIENT_SECRET`, `BOX_ENTERPRISE_ID` | Authentication: client credentials (enterprise). App to use for testing: [Connectors App](https://app.box.com/developers/console/app/2600025/configuration). | ✅ |
| camunda-message |  | Doesn't need authentication. | ✅ |
| csv |  | Doesn't need authentication. | ✅ |
| databricks | `DATABRICKS_CLIENT_ID`, `DATABRICKS_CLIENT_SECRET` | Service principal to use for testing: [Databricks service principal secrets](https://dbc-fdc5b636-a1f5.cloud.databricks.com/settings/workspace/identity-and-access/service-principals/78067136596758/secrets?o=7474659273748686). The maximum lifetime of a secret is 730 days. | ✅ |
| easy-post | `EASYPOST_API_KEY` | API keys: [EasyPost API keys](https://app.easypost.com/account/settings?tab=api-keys) | ✅ |
| email | `MAIL_GMAIL_ADDRESS`, `MAIL_GMAIL_APP_PASSWORD` | Gmail with an app password (simple authentication). | ✅ |
| github | `GITHUB_PERSONAL_ACCESS_TOKEN` | Repository to use for testing: [connectors-workinggroup/test](https://github.com/connectors-workinggroup/test). | ✅ |
| gitlab | `GITLAB_TOKEN` | Project to use for testing: [connectors-group/test](https://gitlab.com/connectors-group/test). The maximum lifetime of a token is 1 year. [Create a new token](https://gitlab.com/-/user_settings/personal_access_tokens/legacy/new). | ✅ |
| google-drive | `GOOGLE_GCS_KEY`, `GOOGLE_SHARED_DRIVE_FOLDER` | Waiting for [#10621](https://github.com/camunda/connectors/issues/10621). Shared drive folder to use for testing: [connector tests](https://drive.google.com/drive/u/0/folders/1msLMeW40MerCJfd3pheoSPel0Vrattzr). | ⏳ |
| google-sheets | `GOOGLE_GCS_KEY` | Waiting for [#10621](https://github.com/camunda/connectors/issues/10621). | ⏳ |
| google-gemini | `GOOGLE_GCS_KEY`, `GOOGLE_GCS_PROJECT` | Authentication: service account key. Use project `GOOGLE_GCS_PROJECT`, region `northamerica-northeast1` and model Custom with name `gemini-3.5-flash`. Prompts are a list of `{"text": ...}` objects, and Max output tokens is required. | ✅ |
| google-gcs | `GOOGLE_GCS_KEY`, `GOOGLE_GCS_PROJECT`, `GOOGLE_GCS_BUCKET` | Bucket to use for testing: [gcs-connector-tests](https://console.cloud.google.com/storage/browser/gcs-connector-tests;tab=objects?forceOnBucketsSortingFiltering=true&project=gcs-connector-tests&supportedpurview=project&prefix=&forceOnObjectsSortingFiltering=false) | ✅ |
| google-maps-platform | `GOOGLE_MAPS_API_KEY` | Only Validate address works in the test project. Get place ID and Calculate distance call legacy Google APIs that new projects cannot enable (waiting for [#10885](https://github.com/camunda/connectors/issues/10885), migration to Places API (New) and Routes API). | ✅ |
| http/rest |  | Local service: no external account needed, call a local or mock endpoint. | ✅ |
| http/graphql |  | Local service: no external account needed, call a local or mock endpoint. | ✅ |
| http/polling |  | Local service: no external account needed, call a local or mock endpoint. | ✅ |
| hubspot | `HUBSPOT_KEY` | Log in to HubSpot with the shared mail, see details in Vault. Use the "Sign in with magic link" option. | ✅ |
| hugging-face | `HUGGING_FACE_TOKEN` | Log in to Hugging Face with the shared mail, see details in Vault. Waiting for prepaid credits on the account (Settings → Billing → Add Credits). Without credits every chat completion returns 402. | 💳 |
| jdbc |  | Local service: run the database in Docker. | ✅ |
| kafka |  | Local service: run Kafka in Docker. | ✅ |
| managed-script |  | Local service. | ✅ |
| microsoft/azure-blobstorage | `MICROSOFT_BLOB_STORAGE_SAS_URL`, `MICROSOFT_BLOB_STORAGE_SAS_TOKEN`, `MICROSOFT_BLOB_CONTAINER` | Tested in the Microsoft dev tenant `camundaittest.onmicrosoft.com`. To open the Azure portal you need a `firstname.lastname@camundaittest.onmicrosoft.com` mail address, which IT provides. [SAS](https://portal.azure.com/#@camundaittest.onmicrosoft.com/resource/subscriptions/6b573132-1e5b-4e44-a3fd-55bbddccaf84/resourceGroups/test/providers/Microsoft.Storage/storageAccounts/connectordevs/sas) of the storage account. Storage account to use for testing: [connectordevs](https://portal.azure.com/#view/Microsoft_Azure_Storage/StorageBrowser.ReactView/id/%2Fsubscriptions%2F6b573132-1e5b-4e44-a3fd-55bbddccaf84%2FresourceGroups%2Ftest%2Fproviders%2FMicrosoft.Storage%2FstorageAccounts%2Fconnectordevs). | ✅ |
| microsoft/azure-open-ai | `MICROSOFT_OPENAI_API_KEY`, `MICROSOFT_OPENAI_DEPLOYMENT_ID`, `MICROSOFT_OPENAI_TARGET_URI` | Tested in the Microsoft dev tenant `camundaittest.onmicrosoft.com`. To open the Azure portal you need a `firstname.lastname@camundaittest.onmicrosoft.com` mail address, which IT provides. Resource to use for testing: [connectors-local-testing](https://portal.azure.com/#@camundaittest.onmicrosoft.com/resource/subscriptions/6b573132-1e5b-4e44-a3fd-55bbddccaf84/resourceGroups/test/providers/Microsoft.CognitiveServices/accounts/connectors-local-testing/overview). The API key is under Resource Management → Keys and Endpoint. The resource name is `connectors-local-testing` (the subdomain of the endpoint, not a secret). The deployment is `gpt-4.1-nano` (Global Standard, pay per token). The deployment ID is the name of the model deployment, see it in [Foundry Classic](https://ai.azure.com/resource/overview?wsid=%2Fsubscriptions%2F6b573132-1e5b-4e44-a3fd-55bbddccaf84%2FresourceGroups%2Ftest%2Fproviders%2FMicrosoft.CognitiveServices%2Faccounts%2Fconnectors-local-testing&tid=cbd46654-4f74-4332-a490-69f0f071ba9f&openInClassic=1) under Deployments (the new Foundry UI does not open this resource, it has no project). | ✅ |
| microsoft/mail, microsoft/email-inbound | `MICROSOFT_MAIL_TENANT_ID`, `MICROSOFT_MAIL_CLIENT_ID`, `MICROSOFT_MAIL_CLIENT_SECRET` | Tested in the Microsoft dev tenant `ultrwmbt.onmicrosoft.com`. Mailbox to use for testing: [connectors-test@ultrwmbt.onmicrosoft.com](https://outlook.office.com/mail/connectors-test@ultrwmbt.onmicrosoft.com) (shared mailbox). Shared login for the Azure and Microsoft 365 portals: `connectors-workinggroup@ultrwmbt.onmicrosoft.com` (`MICROSOFT_EMAIL`, `MICROSOFT_PASSWORD` and `MICROSOFT_TOTP_2FA` in Vault). Application used for testing: [connectors-test](https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationMenuBlade/~/Overview/appId/41e2f8a6-94e7-4338-adab-313dbf92a14d/isMSAApp~/false). Renew the client secret here: [App secrets](https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationMenuBlade/~/Credentials/appId/41e2f8a6-94e7-4338-adab-313dbf92a14d/objectId/aad90f13-eb3b-4b88-9ca7-10f05cea628b/isMSAApp~/false/defaultBlade/Overview/appSignInAudience/AzureADMyOrg/servicePrincipalCreated~/true). | ✅ |
| openai | `OPENAI_API_KEY` | Waiting for prepaid credits on the OpenAI account ([billing](https://platform.openai.com/settings/organization/billing/)). Without credits the chat operation returns 429. The moderation operation works without credits. | 💳 |
| operate |  | Local service: use the local Camunda engine on localhost:8080. | ✅ |
| orchestration |  | Local service: use the local Camunda engine on localhost:8080. | ✅ |
| rabbitmq |  | Local service: run RabbitMQ in Docker. | ✅ |
| salesforce | `SALESFORCE_BASE_URL`, `SALESFORCE_CONSUMER_KEY`, `SALESFORCE_CONSUMER_SECRET` | Developer Edition org, base URL is its My Domain. Log in to the org with the shared login, see details in Vault (`SALESFORCE_MAIL`, `SALESFORCE_PASSWORD`, `SALESFORCE_USER_MAIL`). Authentication: OAuth client credentials with an External Client App. | ✅ |
| sendgrid |  | Waiting for billing on a SendGrid account (SendGrid has no free plan, only a time-limited trial). | 💳 |
| slack | `SLACK_NON_PROD_TESTING_TOKEN`, `SLACK_NON_PROD_TESTING_CHANNEL_ID` | Testing environment available with camunda.connectors.team@gmail.com adresse | ✅ |
| soap |  | Local service: no external account needed, call a local or mock SOAP endpoint. | ✅ |
| twilio |  | Needs a shared phone number: the trial sends only to verified numbers and the signup phone is personal. | ⏳ |
| uipath |  | Waiting for a paid UiPath plan (cheapest about 25 USD per month, the free Community plan is non-commercial only). | 💳 |
| webhook |  | Local service: runs in the local connectors runtime on port 8085. | ✅ |
| whatsapp |  | Needs a shared phone number for the WhatsApp Business sign-up. | ⏳ |

## Requires manual steps

| Connector | Secrets | How to |
|---|---|---|
| aws-sagemaker | `AWS_ACCESS_KEY`, `AWS_SECRET_KEY`, `AWS_REGION` | Billed per hour while the endpoint exists, so it is not kept running. Start the endpoint manually for the test and stop it afterwards. Endpoints: [SageMaker endpoints](https://eu-central-1.console.aws.amazon.com/sagemaker/home?region=eu-central-1#/endpoints) |
| servicenow |  | The free instance expires, so a new one is needed every time. Then:<br>1. Use the mail and password from Keeper ([Vault](https://vault.int.camunda.com/ui/vault/secrets-engines/secret/kv/products%2Fconnectors%2Flocal-testing%2Fservice-now)) to log in and create an instance at [developer.servicenow.com](https://developer.servicenow.com/dev.do#!/manage-instance).<br>2. Click on the "Instance URL".<br>3. Go to All > Organisation > Users.<br>4. Create a new user: give it a User ID, First name, Last name and Identity type: Machine.<br>5. Select this user: Set Password, generate Password, copy the password.<br>6. Edit roles, add the role itil.<br>You can use the User ID and password now. |
| microsoft/teams | `MICROSOFT_MAIL_TENANT_ID`, `MICROSOFT_MAIL_CLIENT_ID`, `MICROSOFT_MAIL_CLIENT_SECRET`, `MICROSOFT_TEAMS_REFRESH_TOKEN` | Tested in the Microsoft dev tenant `ultrwmbt.onmicrosoft.com`, with the same application as mail. Team to use for testing: `connectors-test`. Client credentials cover list channels, get channel, list channel members, create channel and list channel messages. Chat operations and sending messages need delegated permissions, because Microsoft allows them only for a signed-in user: use the authentication type refresh token. Run `scripts/teams-refresh-token.sh`: sign in once as the shared login `connectors-workinggroup@ultrwmbt.onmicrosoft.com`, and the script exchanges the authorization code for a refresh token and stores it in Vault as `TEAMS_REFRESH_TOKEN`. A refresh token stops working after about 90 days: run the script again then. |

## Blocked by getting access

| Connector | Reason |
|---|---|
| automation-anywhere | The Community Edition licence does not allow company use. The only way is to ask for a free account for integration partners. See [Automation Anywhere connector test data](https://github.com/camunda/team-connectors/blob/main/how-to/CONNECTOR_TEST_DATA_AND_REGRESSION_TESTING.md#automation-anywhere-connector). |
| blue-prism | Too expensive (licences are quote-based, about £15,000 per licence). The only way is to ask for a free account for integration partners. |

## 🚫 Not set up

| Connector | Reason |
|---|---|
| aws-bedrock-agentcore-runtime | Owned by Agentic AI team, not set up |
| aws-bedrock-agentcore-long-term-memory | Owned by Agentic AI team, not set up |
| aws-bedrock-codeinterpreter | Owned by Agentic AI team, not set up |
| aws-bedrock-knowledgebase | Owned by Agentic AI team, not set up |
| aws-context | Owned by Agentic AI team, not set up. Needs an AWS Context agent context and `context:*` IAM permissions |
| connector-aiagent | Owned by Agentic AI team, not set up |
| connector-mcp | Owned by Agentic AI team, not set up |
| connector-a2a | Owned by Agentic AI team, not set up |
| embeddings-vector-database | Owned by Agentic AI team, not set up |
| idp-extraction | Not owned by the Connectors team, not set up |
| app-integrations | Not owned by the Connectors team, not set up |
| power-automate | Deprecated, not set up |
| rpa | Template only, executed by the Camunda RPA Worker (separate product), not by the connectors runtime |
