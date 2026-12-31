import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { after, before, test } from 'node:test';
import { build } from 'esbuild';
import { chromium } from 'playwright-core';

const directory = dirname(fileURLToPath(import.meta.url));
const assets = resolve(directory, '../../../element-templates');
const regressionFixtures = resolve(directory, '../../../../../../connectors-e2e-test/connectors-e2e-test-agentic-ai/connectors-e2e-test-agentic-ai-aiagent/src/test/resources/regression');
const readTemplate = async (path) => JSON.parse(await readFile(resolve(assets, path), 'utf8'));
const escape = (value) => String(value).replaceAll('&', '&amp;').replaceAll('"', '&quot;').replaceAll('<', '&lt;');

function diagram(source, inputs, jobType, subprocess = false, output = '') {
  const tag = subprocess ? 'adHocSubProcess' : 'serviceTask';
  const mappings = Object.entries(inputs)
    .map(([target, value]) => `<zeebe:input target="${escape(target)}" source="${escape(value)}" />`)
    .join('');
  return `<?xml version="1.0" encoding="UTF-8"?>
<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI" xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" xmlns:zeebe="http://camunda.org/schema/zeebe/1.0" id="Definitions" targetNamespace="http://bpmn.io/schema/bpmn">
  <bpmn:process id="Process" isExecutable="true">
    <bpmn:${tag} id="Agent" zeebe:modelerTemplate="${source.id}" zeebe:modelerTemplateVersion="${source.version}">
      <bpmn:extensionElements><zeebe:taskDefinition type="${escape(jobType)}" retries="3" /><zeebe:ioMapping>${mappings}${subprocess ? output : ''}</zeebe:ioMapping>${subprocess ? '' : output}</bpmn:extensionElements>
    </bpmn:${tag}>
  </bpmn:process>
  <bpmndi:BPMNDiagram id="Diagram"><bpmndi:BPMNPlane id="Plane" bpmnElement="Process"><bpmndi:BPMNShape id="Agent_di" bpmnElement="Agent"><dc:Bounds x="100" y="100" width="100" height="80" /></bpmndi:BPMNShape></bpmndi:BPMNPlane></bpmndi:BPMNDiagram>
</bpmn:definitions>`;
}

let browser;
let page;
before(async () => {
  const bundle = await build({
    entryPoints: [resolve(directory, 'browser.js')],
    bundle: true,
    write: false,
    platform: 'browser',
    format: 'iife'
  });
  browser = await chromium.launch({
    executablePath: process.env.CHROME_BIN || (process.platform === 'darwin'
      ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
      : '/usr/bin/google-chrome'),
    headless: true
  });
  page = await browser.newPage();
  await page.setContent('<div style="display:flex"><div id="canvas" style="width:800px;height:600px"></div><div id="properties" style="width:400px;height:600px;overflow:auto"></div></div>');
  await page.addStyleTag({ path: resolve(directory, 'node_modules/@bpmn-io/properties-panel/dist/assets/properties-panel.css') });
  await page.addStyleTag({ path: resolve(directory, 'node_modules/bpmn-js-element-templates/dist/assets/element-templates.css') });
  await page.addScriptTag({ content: bundle.outputFiles[0].text });
});
after(async () => browser?.close());

test('migrates the OpenAI API and persists the mapped values', async () => {
  const source = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const inputs = {
    'provider.type': 'openai',
    'provider.openai.authentication.apiKey': '=secrets.key',
    'provider.openai.model.model': 'gpt-test',
    'provider.openai.model.parameters.temperature': '=0.4',
    'data.systemPrompt.prompt': '="saved prompt"'
  };
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    { xml: diagram(source, inputs, 'io.camunda.agenticai:aiagent:1'), templates: [source, target] }
  );
  assert.equal(result.update, 'migration');
  assert.equal(result.message, 'Migration to the AI Agent v2 template is available.');
  assert.match(result.changes[0], /reasoning controls, more model backends and authentication options/);
  assert.equal(result.templateId, target.id);
  assert.equal(result.version, target.version);
  assert.equal(result.undoneTemplate, source.id);
  assert.equal(result.reopenedUpdate, null);
  assert.equal(result.inputs['provider.type'], 'openai');
  assert.equal(result.inputs['provider.openai.api.type'], 'completions');
  assert.equal(result.inputs['provider.openai.backend.openai.apiKey'], '=secrets.key');
  assert.equal(result.inputs['provider.openai.model.model'], 'gpt-test');
  assert.equal(result.inputs['provider.openai.api.completions.temperature'], '=0.4');
  assert.equal(result.inputs['data.systemPrompt.prompt'], '="saved prompt"');
  assert.equal(result.jobType, 'io.camunda.agenticai:aiagent:task:2');
});

const variants = [
  ['task', 'agenticai-aiagent-outbound-connector.json', 'agenticai-ai-agent-task.v2.json', 'io.camunda.agenticai:aiagent:1', 'io.camunda.agenticai:aiagent:task:2', false],
  ['subprocess', 'agenticai-aiagent-job-worker.json', 'agenticai-ai-agent-subprocess.v2.json', 'io.camunda.agenticai:aiagent-job-worker:1', 'io.camunda.agenticai:aiagent:subprocess:2', true],
  ['hybrid task', 'hybrid/agenticai-aiagent-outbound-connector-hybrid.json', 'hybrid/agenticai-ai-agent-task.v2-hybrid.json', 'io.camunda.agenticai:aiagent:1', 'io.camunda.agenticai:aiagent:task:2', false],
  ['hybrid subprocess', 'hybrid/agenticai-aiagent-job-worker-hybrid.json', 'hybrid/agenticai-ai-agent-subprocess.v2-hybrid.json', 'io.camunda.agenticai:aiagent-job-worker:1', 'io.camunda.agenticai:aiagent:subprocess:2', true]
];

const providers = [
  ['Anthropic', {
    'provider.type': 'anthropic',
    'provider.anthropic.authentication.apiKey': '=secrets.anthropic',
    'provider.anthropic.model.model': 'claude-test'
  }, {
    'provider.type': 'anthropic',
    'provider.anthropic.backend.type': 'anthropic-api',
    'provider.anthropic.backend.anthropic.apiKey': '=secrets.anthropic',
    'provider.anthropic.model.model': 'claude-test',
    'provider.anthropic.model.parameters.promptCaching.enabled': '=true'
  }],
  ['Bedrock', {
    'provider.type': 'bedrock',
    'provider.bedrock.region': 'us-east-1',
    'provider.bedrock.authentication.type': 'credentials',
    'provider.bedrock.authentication.accessKey': '=secrets.access',
    'provider.bedrock.authentication.secretKey': '=secrets.secret',
    'provider.bedrock.model.model': 'bedrock-test'
  }, {
    'provider.type': 'bedrock',
    'provider.bedrock.region': 'us-east-1',
    'provider.bedrock.authentication.accessKey': '=secrets.access',
    'provider.bedrock.authentication.secretKey': '=secrets.secret',
    'provider.bedrock.model.model': 'bedrock-test',
    'provider.bedrock.model.parameters.promptCaching.enabled': '=true'
  }],
  ['OpenAI', {
    'provider.type': 'openai',
    'provider.openai.authentication.apiKey': '=secrets.openai',
    'provider.openai.authentication.organizationId': 'org',
    'provider.openai.authentication.projectId': 'project',
    'provider.openai.model.model': 'openai-test'
  }, {
    'provider.type': 'openai',
    'provider.openai.api.type': 'completions',
    'provider.openai.backend.type': 'openai-api',
    'provider.openai.backend.openai.apiKey': '=secrets.openai',
    'provider.openai.backend.openai.organizationId': 'org',
    'provider.openai.backend.openai.projectId': 'project',
    'provider.openai.model.model': 'openai-test'
  }],
  // The v1 template saved gpt-4o as its default, so a saved gpt-4o may never have been chosen. The v2
  // template has no default model because model names turn over too quickly for a stable default.
  // The required field stays empty after the migration and the user picks a current model.
  ['OpenAI with the saved gpt-4o default', {
    'provider.type': 'openai',
    'provider.openai.authentication.apiKey': '=secrets.openai',
    'provider.openai.model.model': 'gpt-4o'
  }, {
    'provider.type': 'openai',
    'provider.openai.api.type': 'completions',
    'provider.openai.backend.type': 'openai-api',
    'provider.openai.backend.openai.apiKey': '=secrets.openai',
    'provider.openai.model.model': undefined
  }],
  ['OpenAI compatible with the saved default model', {
    'provider.type': 'openaiCompatible',
    'provider.openaiCompatible.endpoint': 'https://llm.example/v1',
    'provider.openaiCompatible.model.model': 'gpt-4o'
  }, {
    'provider.type': 'openai',
    'provider.openai.api.type': 'completions',
    'provider.openai.backend.type': 'custom',
    'provider.openai.backend.custom.endpoint': 'https://llm.example/v1',
    'provider.openai.model.model': 'gpt-4o'
  }],
  ['Azure OpenAI', {
    'provider.type': 'azureOpenAi',
    'provider.azureOpenAi.endpoint': 'https://azure.example',
    'provider.azureOpenAi.authentication.type': 'apiKey',
    'provider.azureOpenAi.authentication.apiKey': '=secrets.azure',
    'provider.azureOpenAi.model.deploymentName': 'deployment',
    'provider.azureOpenAi.model.parameters.maxTokens': '=300'
  }, {
    'provider.type': 'openai',
    'provider.openai.api.type': 'completions',
    'provider.openai.backend.type': 'foundry',
    'provider.openai.backend.foundry.endpoint': 'https://azure.example',
    'provider.openai.backend.foundry.authentication.apiKey': '=secrets.azure',
    'provider.openai.model.model': 'deployment',
    'provider.openai.api.completions.maxCompletionTokens': '=300'
  }],
  ['OpenAI compatible', {
    'provider.type': 'openaiCompatible',
    'provider.openaiCompatible.endpoint': 'https://llm.example/v1',
    'provider.openaiCompatible.model.model': 'custom-model',
    'provider.openaiCompatible.headers': '={ "X-Custom": "value" }',
    'provider.openaiCompatible.model.parameters.customParameters': '={ "key": "value" }'
  }, {
    'provider.type': 'openai',
    'provider.openai.api.type': 'completions',
    'provider.openai.backend.type': 'custom',
    'provider.openai.backend.custom.authentication.type': 'none',
    'provider.openai.backend.custom.endpoint': 'https://llm.example/v1',
    'provider.openai.model.model': 'custom-model',
    'provider.openai.backend.custom.headers': '={ "X-Custom": "value" }',
    'provider.openai.backend.custom.bodyProperties': '={ "key": "value" }'
  }],
  ['Vertex AI', {
    'provider.type': 'google-vertex-ai',
    'provider.googleVertexAi.endpoint': '=customEndpoint',
    'provider.googleVertexAi.projectId': 'project',
    'provider.googleVertexAi.region': 'us-central1',
    'provider.googleVertexAi.authentication.type': 'serviceAccountCredentials',
    'provider.googleVertexAi.authentication.jsonKey': '=secrets.google',
    'provider.googleVertexAi.model.model': 'gemini-test',
    'provider.googleVertexAi.model.parameters.maxOutputTokens': '=500'
  }, {
    'provider.type': 'google-gemini',
    'provider.googleGemini.backend.type': 'google-vertex-ai',
    'provider.googleGemini.backend.googleVertexAi.endpoint': '=customEndpoint',
    'provider.googleGemini.backend.googleVertexAi.projectId': 'project',
    'provider.googleGemini.backend.googleVertexAi.region': 'us-central1',
    'provider.googleGemini.backend.googleVertexAi.authentication.jsonKey': '=secrets.google',
    'provider.googleGemini.model.model': 'gemini-test',
    'provider.googleGemini.model.parameters.maxTokens': '=500'
  }]
];

for (const [variant, sourceFile, targetFile, oldJob, newJob, subprocess] of variants) {
  for (const [provider, inputs, expected] of providers) {
    test(`${variant} migrates ${provider} and saved shared settings`, async () => {
      const source = await readTemplate(sourceFile);
      const target = await readTemplate(targetFile);
      const shared = {
        'data.systemPrompt.prompt': '="legacy prompt"',
        'data.userPrompt.prompt': '=userPrompt',
        'data.memory.contextWindowSize': '=17',
        'data.limits.maxModelCalls': '=9',
        'data.response.format.type': 'text'
      };
      const result = await page.evaluate(
        ({ xml, templates }) => window.migrate({ xml, templates }),
        { xml: diagram(source, { ...inputs, ...shared }, oldJob, subprocess), templates: [source, target] }
      );
      assert.equal(result.update, 'migration');
      assert.equal(result.jobType, newJob);
      assert.equal(result.templateId, target.id);
      for (const [key, value] of Object.entries({ ...expected, ...shared, 'data.documents.references': '=true' })) {
        assert.equal(result.inputs[key], value, key);
      }
      if (provider === 'Vertex AI') {
        const endpoint = target.properties.find(({ id }) => id === 'provider.googleGemini.backend.googleVertexAi.endpoint');
        assert.equal(endpoint.type, 'String');
        assert.equal(endpoint.feel, 'optional');
      }
    });
  }
}

// Update paths copy values but cannot rewrite them. A trailing /v1 is copied as-is, although v2
// appends /v1/messages, so the changes text asks the user to remove it.
for (const endpoint of [
  'https://api.anthropic.com',
  'https://resource.azure.com/anthropic/v1',
  '=baseUrl + "/v1"'
]) {
  test(`copies Anthropic endpoint ${endpoint} unchanged to the custom backend`, async () => {
    const source = await readTemplate('agenticai-aiagent-outbound-connector.json');
    const target = await readTemplate('agenticai-ai-agent-task.v2.json');
    const result = await page.evaluate(
      ({ xml, templates }) => window.migrate({ xml, templates }),
      {
        xml: diagram(source, {
          'provider.type': 'anthropic',
          'provider.anthropic.endpoint': endpoint,
          'provider.anthropic.authentication.apiKey': '=secrets.anthropic'
        }, 'io.camunda.agenticai:aiagent:1'),
        templates: [source, target]
      }
    );
    assert.equal(result.inputs['provider.anthropic.backend.type'], 'custom');
    assert.equal(result.inputs['provider.anthropic.backend.custom.endpoint'], endpoint);
    assert.equal(result.inputs['provider.anthropic.backend.custom.authentication.type'], 'apiKey');
    assert.equal(result.inputs['provider.anthropic.backend.custom.authentication.apiKey'], '=secrets.anthropic');
    assert.match(result.changes.join(' '), /remove a trailing \/v1 from a custom Anthropic endpoint/i);
  });
}

test('preserves an optional OpenAI-compatible API key', async () => {
  const source = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    {
      xml: diagram(source, {
        'provider.type': 'openaiCompatible',
        'provider.openaiCompatible.endpoint': 'https://llm.example',
        'provider.openaiCompatible.authentication.apiKey': '=secrets.key'
      }, 'io.camunda.agenticai:aiagent:1'),
      templates: [source, target]
    }
  );
  assert.equal(result.inputs['provider.openai.backend.custom.authentication.type'], 'apiKey');
  assert.equal(result.inputs['provider.openai.backend.custom.authentication.apiKey'], '=secrets.key');
});

test('preserves Azure client credentials and secret references', async () => {
  const source = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    {
      xml: diagram(source, {
        'provider.type': 'azureOpenAi',
        'provider.azureOpenAi.authentication.type': 'clientCredentials',
        'provider.azureOpenAi.authentication.clientId': '{{secrets.CLIENT_ID}}',
        'provider.azureOpenAi.authentication.clientSecret': '{{secrets.CLIENT_SECRET}}',
        'provider.azureOpenAi.authentication.tenantId': 'tenant',
        'provider.azureOpenAi.authentication.authorityHost': 'https://login.example'
      }, 'io.camunda.agenticai:aiagent:1'),
      templates: [source, target]
    }
  );
  assert.equal(result.inputs['provider.openai.backend.foundry.authentication.type'], 'clientCredentials');
  assert.equal(result.inputs['provider.openai.backend.foundry.authentication.clientId'], '{{secrets.CLIENT_ID}}');
  assert.equal(result.inputs['provider.openai.backend.foundry.authentication.clientSecret'], '{{secrets.CLIENT_SECRET}}');
  assert.equal(result.inputs['provider.openai.backend.foundry.authentication.tenantId'], 'tenant');
  assert.equal(result.inputs['provider.openai.backend.foundry.authentication.authorityHost'], 'https://login.example');
});

test('preserves task result mappings', async () => {
  const source = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const output = '<zeebe:taskHeaders><zeebe:header key="resultVariable" value="myResult" /><zeebe:header key="resultExpression" value="={ answer: response.responseText }" /></zeebe:taskHeaders>';
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    { xml: diagram(source, { 'provider.type': 'anthropic' }, 'io.camunda.agenticai:aiagent:1', false, output), templates: [source, target] }
  );
  assert.equal(result.headers.resultVariable, 'myResult');
  assert.equal(result.headers.resultExpression, '={ answer: response.responseText }');
});

test('preserves subprocess result mapping', async () => {
  const source = await readTemplate('agenticai-aiagent-job-worker.json');
  const target = await readTemplate('agenticai-ai-agent-subprocess.v2.json');
  const output = '<zeebe:output source="=agent" target="myResult" />';
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    { xml: diagram(source, { 'provider.type': 'anthropic' }, 'io.camunda.agenticai:aiagent-job-worker:1', true, output), templates: [source, target] }
  );
  assert.equal(result.outputs['=agent'], 'myResult');
});

test('ignores inactive provider values that target the active model', async () => {
  const source = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    {
      xml: diagram(source, {
        'provider.type': 'openai',
        'provider.openai.model.model': 'correct-model',
        'provider.azureOpenAi.model.deploymentName': 'stray-model'
      }, 'io.camunda.agenticai:aiagent:1'),
      templates: [source, target]
    }
  );
  assert.equal(result.inputs['provider.openai.model.model'], 'correct-model');
});

for (const [variant, sourceFile, targetFile, , , subprocess] of variants.filter(([name]) => name.startsWith('hybrid'))) {
  test(`${variant} preserves a custom job type`, async () => {
    const source = await readTemplate(sourceFile);
    const target = await readTemplate(targetFile);
    const result = await page.evaluate(
      ({ xml, templates }) => window.migrate({ xml, templates }),
      { xml: diagram(source, { 'provider.type': 'anthropic' }, 'custom-agent-worker', subprocess), templates: [source, target] }
    );
    assert.equal(result.jobType, 'custom-agent-worker');
  });
}

test('migrates an older legacy template with its saved default prompt', async () => {
  const source = await readTemplate('versioned/agenticai-aiagent-outbound-connector-7.json');
  const latest = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const prompt = source.properties.find(({ id }) => id === 'data.systemPrompt.prompt').value;
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    {
      xml: diagram(source, {
        'provider.type': 'openaiCompatible',
        'provider.openaiCompatible.endpoint': 'https://llm.example',
        'provider.openaiCompatible.model.model': 'old-model',
        'data.systemPrompt.prompt': prompt
      }, 'io.camunda.agenticai:aiagent:1'),
      templates: [source, latest, target]
    }
  );
  assert.equal(result.update, 'migration');
  assert.equal(result.inputs['provider.openai.backend.custom.endpoint'], 'https://llm.example');
  assert.equal(result.inputs['provider.openai.model.model'], 'old-model');
  assert.equal(result.inputs['data.systemPrompt.prompt'], prompt);
});

// The task fixture stores its system prompt as plain text. The raw migration keeps it unchanged and
// the changes text asks for a FEEL string. The e2e fixture applies that correction so that it runs.
for (const [kind, legacy, current] of [
  ['task', 'agenticai-aiagent-outbound-connector', 'agenticai-ai-agent-task.v2.json'],
  ['process', 'agenticai-aiagent-job-worker', 'agenticai-ai-agent-subprocess.v2.json']
]) {
  test(`migrates the ${kind} process used by the execution regression test`, async () => {
    const source = await readTemplate(`versioned/${legacy}-7.json`);
    const latest = await readTemplate(`${legacy}.json`);
    const target = await readTemplate(current);
    const xml = await readFile(resolve(regressionFixtures, `ai-agent-${kind}-8.9.0.bpmn`), 'utf8');
    const fixturePath = resolve(regressionFixtures, `ai-agent-${kind}-migrated-v1-to-v2.bpmn`);
    const migrate = (repairLiteralPrompt) => page.evaluate(
      ({ xml, templates, repairLiteralPrompt }) => window.migrate({ xml, templates, elementId: 'AI_Agent', repairLiteralPrompt }),
      { xml, templates: [source, latest, target], repairLiteralPrompt }
    );
    const raw = await migrate(false);
    const fixture = await migrate(kind === 'task');
    assert.equal(raw.update, 'migration');
    if (process.env.UPDATE_REGRESSION_FIXTURES) {
      await writeFile(fixturePath, `${fixture.xml}\n`);
    }
    const expected = await readFile(fixturePath, 'utf8');
    assert.equal(`${fixture.xml}\n`, expected);
    const prompt = /source="[^"]*" target="data\.systemPrompt\.prompt"/;
    assert.equal(`${raw.xml}\n`, expected.replace(prompt, raw.xml.match(prompt)[0]));
  });
}

test('requires a FEEL string correction for the literal prompt in the 8.9 Task fixture', async () => {
  const source = await readTemplate('versioned/agenticai-aiagent-outbound-connector-7.json');
  const latest = await readTemplate('agenticai-aiagent-outbound-connector.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const xml = await readFile(resolve(regressionFixtures, 'ai-agent-task-8.9.0.bpmn'), 'utf8');
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates, elementId: 'AI_Agent' }),
    { xml, templates: [source, latest, target] }
  );
  assert.equal(result.inputs['data.systemPrompt.prompt'], '=You are a helpful AI assistant. Answer all the questions, but always be nice. Explain your thinking.');
  assert.match(result.changes.join(' '), /plain-text Task system prompt.*FEEL string/);
});

test('turns document references on when updating v2 before version 5', async () => {
  const source = await readTemplate('versioned/agenticai-ai-agent-task.v2-1.json');
  const target = await readTemplate('agenticai-ai-agent-task.v2.json');
  const result = await page.evaluate(
    ({ xml, templates }) => window.migrate({ xml, templates }),
    {
      xml: diagram(source, { 'provider.type': 'anthropic' }, 'io.camunda.agenticai:aiagent:task:2'),
      templates: [source, target]
    }
  );
  assert.equal(result.update, 'update');
  assert.equal(result.inputs['data.documents.references'], '=true');
  assert.match(result.changes.join(' '), /now treats documents as references/);
});

test('appends the migration path to the update paths of each target template', async () => {
  const targets = [
    ...variants.map(([, sourceFile, targetFile]) => [sourceFile, targetFile, [5]]),
    ['agenticai-aiagent-outbound-connector.json', 'versioned/agenticai-ai-agent-task.v2-1.json', []],
    ['agenticai-aiagent-job-worker.json', 'versioned/agenticai-ai-agent-subprocess.v2-1.json', []]
  ];
  const hints = (await readTemplate(variants[0][2])).updatePaths.at(-1).hints;
  for (const [sourceFile, targetFile, beforeVersions] of targets) {
    const source = await readTemplate(sourceFile);
    const { updatePaths } = await readTemplate(targetFile);
    assert.deepEqual(updatePaths.slice(0, -1).map(({ beforeVersion }) => beforeVersion), beforeVersions, targetFile);
    assert.equal(updatePaths.at(-1).templateId, source.id, targetFile);
    assert.deepEqual(updatePaths.at(-1).hints.filter(({ from }) => from.type === 'zeebe:input'), hints, targetFile);
  }
});

for (const [variant, sourceFile, targetFile, oldJob, newJob, subprocess] of [
  ['task', 'agenticai-aiagent-outbound-connector.json', 'versioned/agenticai-ai-agent-task.v2-1.json', 'io.camunda.agenticai:aiagent:1', 'io.camunda.agenticai:aiagent:task:2', false],
  ['subprocess', 'agenticai-aiagent-job-worker.json', 'versioned/agenticai-ai-agent-subprocess.v2-1.json', 'io.camunda.agenticai:aiagent-job-worker:1', 'io.camunda.agenticai:aiagent:subprocess:2', true]
]) {
  test(`${variant} migrates v1 to the Camunda 8.10 v2 template version 1`, async () => {
    const source = await readTemplate(sourceFile);
    const target = await readTemplate(targetFile);
    const result = await page.evaluate(
      ({ xml, templates }) => window.migrate({ xml, templates }),
      {
        xml: diagram(source, {
          'provider.type': 'azureOpenAi',
          'provider.azureOpenAi.endpoint': 'https://azure.example',
          'provider.azureOpenAi.model.deploymentName': 'deployment'
        }, oldJob, subprocess),
        templates: [source, target]
      }
    );
    assert.equal(target.version, 1);
    assert.equal(result.update, 'migration');
    assert.equal(result.templateId, target.id);
    assert.equal(result.version, 1);
    assert.equal(result.jobType, newJob);
    assert.equal(result.inputs['provider.type'], 'openai');
    assert.equal(result.inputs['provider.openai.backend.type'], 'foundry');
    assert.equal(result.inputs['provider.openai.backend.foundry.endpoint'], 'https://azure.example');
    assert.equal(result.inputs['provider.openai.model.model'], 'deployment');
    assert.doesNotMatch(result.changes.join(' '), /documents as references/);
  });
}

for (const [variant, sourceFile, targetFile, oldJob, , subprocess] of variants.slice(0, 2)) {
  test(`${variant} exposes migration guidance in the properties panel`, async () => {
    const source = await readTemplate(sourceFile);
    const target = await readTemplate(targetFile);
    await page.evaluate(
      ({ xml, templates }) => window.showMigration({ xml, templates }),
      { xml: diagram(source, { 'provider.type': 'anthropic' }, oldJob, subprocess), templates: [source, target] }
    );
    const button = page.locator('.bio-properties-panel-template-migration-available');
    await button.waitFor();
    assert.match(await button.textContent(), /Migration available/);
    await button.click();
    const review = page.locator('.bio-properties-panel-dropdown-button__menu-item').filter({ hasText: 'Review changes' });
    await review.waitFor();
    if (process.env.MIGRATION_SCREENSHOT_DIR) {
      await page.screenshot({ path: resolve(process.env.MIGRATION_SCREENSHOT_DIR, `${variant}-migration.png`) });
    }
    await review.click();
    const details = await page.evaluate(() => window.reviewDetails);
    assert.equal(details.message, 'Migration to the AI Agent v2 template is available.');
    assert.match(details.changes[0], /reasoning controls, more model backends and authentication options/);
  });
}
