#!/usr/bin/env groovy

def T = new GroovyClassLoader(getClass().classLoader)
    .parseClass(new File(project.basedir, '../bin/TemplateTransforms.groovy'))

def input = { name -> [type: 'zeebe:input', name: name.toString()] }
def hints = []
def move = { from, to -> hints.add([from: input(from), to: input(to)]) }
def map = { from, to, values -> hints.add([from: input(from), to: input(to), values: values]) }

map('provider.type', 'provider.type', [
    azureOpenAi: 'openai',
    openaiCompatible: 'openai',
    'google-vertex-ai': 'google-gemini'
])
map('provider.type', 'provider.openai.api.type', ['*': 'completions'])
map('provider.type', 'provider.openai.backend.type', [
    openai: 'openai-api', azureOpenAi: 'foundry', openaiCompatible: 'custom'
])
map('provider.type', 'provider.googleGemini.backend.type', ['*': 'google-vertex-ai'])
map('provider.type', 'provider.anthropic.model.parameters.promptCaching.enabled', ['*': '=false'])
map('provider.type', 'provider.bedrock.model.parameters.promptCaching.enabled', ['*': '=false'])
map('provider.openai.model.model', 'provider.openai.model.model', ['gpt-4o': 'gpt-4o'])
map('provider.anthropic.endpoint', 'provider.anthropic.backend.type', ['*': 'custom'])
move('provider.anthropic.endpoint', 'provider.anthropic.backend.custom.endpoint')
move('provider.anthropic.authentication.apiKey', 'provider.anthropic.backend.anthropic.apiKey')
map('provider.anthropic.authentication.apiKey', 'provider.anthropic.backend.custom.authentication.type', ['*': 'apiKey'])
move('provider.anthropic.authentication.apiKey', 'provider.anthropic.backend.custom.authentication.apiKey')
move('provider.openai.authentication.apiKey', 'provider.openai.backend.openai.apiKey')
move('provider.openai.authentication.organizationId', 'provider.openai.backend.openai.organizationId')
move('provider.openai.authentication.projectId', 'provider.openai.backend.openai.projectId')
move('provider.azureOpenAi.endpoint', 'provider.openai.backend.foundry.endpoint')
['type', 'apiKey', 'clientId', 'clientSecret', 'tenantId', 'authorityHost'].each {
    move("provider.azureOpenAi.authentication.${it}", "provider.openai.backend.foundry.authentication.${it}")
}
move('provider.azureOpenAi.timeouts.timeout', 'provider.openai.timeouts.timeout')
move('provider.azureOpenAi.model.deploymentName', 'provider.openai.model.model')
move('provider.openaiCompatible.endpoint', 'provider.openai.backend.custom.endpoint')
map('provider.openaiCompatible.authentication.apiKey', 'provider.openai.backend.custom.authentication.type', ['*': 'apiKey'])
move('provider.openaiCompatible.authentication.apiKey', 'provider.openai.backend.custom.authentication.apiKey')
move('provider.openaiCompatible.headers', 'provider.openai.backend.custom.headers')
move('provider.openaiCompatible.queryParameters', 'provider.openai.backend.custom.queryParameters')
move('provider.openaiCompatible.timeouts.timeout', 'provider.openai.timeouts.timeout')
move('provider.openaiCompatible.model.model', 'provider.openai.model.model')
move('provider.openaiCompatible.model.parameters.customParameters', 'provider.openai.backend.custom.bodyProperties')
['openai', 'openaiCompatible'].each { provider ->
    ['maxCompletionTokens', 'temperature', 'topP'].each { parameter ->
        move("provider.${provider}.model.parameters.${parameter}", "provider.openai.api.completions.${parameter}")
    }
}
['maxTokens': 'maxCompletionTokens', temperature: 'temperature', topP: 'topP'].each { from, to ->
    move("provider.azureOpenAi.model.parameters.${from}", "provider.openai.api.completions.${to}")
}
['projectId', 'region', 'endpoint'].each {
    move("provider.googleVertexAi.${it}", "provider.googleGemini.backend.googleVertexAi.${it}")
}
['type', 'jsonKey'].each {
    move("provider.googleVertexAi.authentication.${it}", "provider.googleGemini.backend.googleVertexAi.authentication.${it}")
}
move('provider.googleVertexAi.timeouts.timeout', 'provider.googleGemini.timeouts.timeout')
move('provider.googleVertexAi.model.model', 'provider.googleGemini.model.model')
['maxOutputTokens': 'maxTokens', temperature: 'temperature', topP: 'topP', topK: 'topK'].each { from, to ->
    move("provider.googleVertexAi.model.parameters.${from}", "provider.googleGemini.model.parameters.${to}")
}
move('data.systemPrompt.prompt', 'data.systemPrompt.prompt')

def changes = '''- Most settings migrate automatically, including authentication, models, prompts, and shared settings.
- Review Anthropic endpoints after migration.
- If an older Task prompt was stored as plain text, wrap it in a FEEL string (="...") after migration.
- Make the v2 worker available and deploy a new process version. Keep v1 workers for existing definitions and instances.
- Test the agent and consult the [upgrade guide](https://docs.camunda.io/docs/8.10/components/connectors/out-of-the-box-connectors/agentic-ai-aiagent-upgrade/).'''

def templates = [
    ['element-templates/agenticai-ai-agent-task.v2.json', 'io.camunda.connectors.agenticai.aiagent.v1', null, null],
    ['element-templates/hybrid/agenticai-ai-agent-task.v2-hybrid.json', 'io.camunda.connectors.agenticai.aiagent.v1-hybrid', 'io.camunda.agenticai:aiagent:1', 'io.camunda.agenticai:aiagent:task:2'],
    ['element-templates/agenticai-ai-agent-subprocess.v2.json', 'io.camunda.connectors.agenticai.aiagent.jobworker.v1', null, null],
    ['element-templates/hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json', 'io.camunda.connectors.agenticai.aiagent.jobworker.v1-hybrid', 'io.camunda.agenticai:aiagent-job-worker:1', 'io.camunda.agenticai:aiagent:subprocess:2']
]

templates.each { path, sourceId, oldJobType, newJobType ->
    def file = T.existingFile(new File(project.basedir, path))
    def template = T.readJson(file)
    def pathHints = new ArrayList(hints)
    if (oldJobType) {
        def binding = [type: 'zeebe:taskDefinition', property: 'type']
        pathHints.add([from: binding, to: binding, values: [(oldJobType): newJobType]])
    }
    template = T.putAfter(template, 'metadata', 'updatePaths', [
        [
            templateId: sourceId,
            message: 'Migration to the AI Agent v2 template is available.',
            changes: changes,
            hints: pathHints
        ],
        [
            beforeVersion: 5,
            changes: 'The AI Agent now treats documents as references. It adds built-in tools so that the model can orchestrate documents and load their content on demand. Learn more in the documentation: https://docs.camunda.io/docs/8.11/components/connectors/out-of-the-box-connectors/agentic-ai-aiagent-documents/'
        ]
    ])
    T.writeJson(file, template)
}
