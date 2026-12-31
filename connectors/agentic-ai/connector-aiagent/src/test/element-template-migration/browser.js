import Modeler from 'bpmn-js/lib/Modeler';
import { CloudElementTemplatesCoreModule as templatesModule } from 'bpmn-js-element-templates/core';
import { CloudElementTemplatesPropertiesProviderModule } from 'bpmn-js-element-templates';
import {
  BpmnPropertiesPanelModule,
  BpmnPropertiesProviderModule,
  ZeebePropertiesProviderModule
} from 'bpmn-js-properties-panel';
import zeebeBehaviors from 'camunda-bpmn-js-behaviors/lib/camunda-cloud';
import zeebeModdle from 'zeebe-bpmn-moddle/resources/zeebe.json';

window.migrate = async ({ xml, templates, elementId = 'Agent', repairLiteralPrompt = false }) => {
  const modeler = new Modeler({
    container: '#canvas',
    additionalModules: [zeebeBehaviors, templatesModule],
    moddleExtensions: { zeebe: zeebeModdle },
    elementTemplates: templates
  });
  try {
    const elementTemplates = modeler.get('elementTemplates');
    elementTemplates.setEngines({ camunda: '8.11' });
    await modeler.importXML(xml);
    const element = modeler.get('elementRegistry').get(elementId);
    const target = templates[templates.length - 1];
    const update = elementTemplates.getUpdate(element);
    const details = elementTemplates.getUpdateDetails(element, target);
    elementTemplates.applyTemplate(element, target);
    modeler.get('commandStack').undo();
    const undoneTemplate = elementTemplates.get(element)?.id;
    modeler.get('commandStack').redo();
    if (repairLiteralPrompt) {
      const mapping = element.businessObject.extensionElements.values.find((value) => value.$type === 'zeebe:IoMapping');
      const prompt = mapping.inputParameters.find(({ target }) => target === 'data.systemPrompt.prompt');
      modeler.get('modeling').updateModdleProperties(element, prompt, {
        source: `=${JSON.stringify(prompt.source.slice(1))}`
      });
    }
    const saved = (await modeler.saveXML({ format: true })).xml;
    await modeler.importXML(saved);
    const reopenedElement = modeler.get('elementRegistry').get(elementId);
    const reopened = reopenedElement.businessObject;
    const extensions = reopened.extensionElements.values;
    const mapping = extensions.find((value) => value.$type === 'zeebe:IoMapping');
    const headers = extensions.find((value) => value.$type === 'zeebe:TaskHeaders');
    return {
      update: update?.type,
      message: details.message,
      changes: details.changes.map(({ text }) => text),
      templateId: reopened.get('zeebe:modelerTemplate'),
      version: reopened.get('zeebe:modelerTemplateVersion'),
      undoneTemplate,
      reopenedUpdate: elementTemplates.getUpdate(reopenedElement)?.type ?? null,
      inputs: Object.fromEntries((mapping?.inputParameters || []).map(({ target, source }) => [target, source])),
      outputs: Object.fromEntries((mapping?.outputParameters || []).map(({ source, target }) => [source, target])),
      headers: Object.fromEntries((headers?.values || []).map(({ key, value }) => [key, value])),
      jobType: extensions.find((value) => value.$type === 'zeebe:TaskDefinition')?.type,
      xml: saved
    };
  } finally {
    modeler.destroy();
  }
};

window.showMigration = async ({ xml, templates }) => {
  window.uiModeler?.destroy();
  window.reviewDetails = null;
  const modeler = new Modeler({
    container: '#canvas',
    propertiesPanel: { parent: '#properties' },
    additionalModules: [
      zeebeBehaviors,
      templatesModule,
      BpmnPropertiesPanelModule,
      BpmnPropertiesProviderModule,
      ZeebePropertiesProviderModule,
      CloudElementTemplatesPropertiesProviderModule
    ],
    moddleExtensions: { zeebe: zeebeModdle },
    elementTemplates: templates
  });
  window.uiModeler = modeler;
  modeler.get('elementTemplates').setEngines({ camunda: '8.11' });
  modeler.get('eventBus').on('elementTemplates.reviewChanges', (event) => {
    window.reviewDetails = { message: event.message, changes: event.changes.map(({ text }) => text) };
  });
  await modeler.importXML(xml);
  modeler.get('selection').select(modeler.get('elementRegistry').get('Agent'));
};
