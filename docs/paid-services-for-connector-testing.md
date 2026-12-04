# Paid services for connector testing

Connectors that cannot be tested out of the box until we pay for a service or get a shared phone number, with the estimated cost.
Status per connector is tracked in [how-to-test-a-connector.md](how-to-test-a-connector.md).

Prices are **estimates from public price lists and earlier research, not quotes**. Check each vendor's pricing page before requesting a purchase, and fill in the last column when a request is approved.

| Connector | Service | What to buy | Estimated price | Notes | Request status |
|---|---|---|---|---|---|
| twilio | Twilio | Pay-as-you-go account, one phone number | about 1.15 USD per month for the number, plus usage per SMS (cents); 20 USD prepaid is enough for a long time | PO via Zip. The number receives SMS in the Twilio console, so the whole team can read it. Signup needs a phone for verification (IT can arrange a number that receives calls, SMS is not supported). | ⬜ not requested yet |
| whatsapp | Twilio or Meta | Uses the Twilio number from above, or the Meta WhatsApp Cloud API test number | Test number from Meta is free; Twilio WhatsApp sandbox needs the Twilio account | Verification SMS can go to the Twilio number. | ⬜ depends on twilio |
| uipath | UiPath | Paid plan, cheapest tier | about 25 USD per month | The free Community plan is non-commercial only. Needs an Orchestrator external application (not verified on the cheapest tier). | ⬜ not requested yet |
| sendgrid | SendGrid | Paid plan, cheapest tier | about 20 USD per month (no free plan, only a time-limited trial) | A shared SendGrid account for presales already exists; ask who owns it before buying one. | ⬜ not requested yet |
| openai | OpenAI | Prepaid API credits | not verified (small prepaid amount, for example 5 to 10 USD, should be enough) | The moderation operation already works without credits. | ⬜ not requested yet |
| hugging-face | Hugging Face | Prepaid credits | not verified (small prepaid amount) | Without credits every chat completion returns 402. | ⬜ not requested yet |
| azure-open-ai | Azure OpenAI | Deployed model in the Camunda dev tenant | pay-as-you-go per token | The IT request for the resource is already open. | ⏳ waiting for IT |

## How to request a purchase

1. Ask FP&A whether the amount fits the budget and which cost center to use.
2. Create the request in Zip: category **Cloud Service**, subsidiary **Camunda Services GmbH**, type **New Purchase Request**, Terms and Conditions as a URL.
3. After approval, create the account with the shared address `connectors-workinggroup@camunda.com`, store the credentials in Vault and update the table.
