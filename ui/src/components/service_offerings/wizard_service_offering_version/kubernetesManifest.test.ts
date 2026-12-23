import {describe, expect, it} from 'vitest';
import {kubernetesServiceOptions, markOptions, parseManifest} from './kubernetesManifest';

const MANIFEST = `
apiVersion: v1
kind: Service
metadata: {name: web}
---
apiVersion: apps/v1
kind: Deployment
metadata: {name: web}
spec:
  template:
    spec:
      initContainers:
        - name: init
          env: [{name: MODE, value: setup}]
      containers:
        - name: app
          env: [{name: MODE, value: run}, {name: HOST, value: "\${{HOST}}"}]
        - name: proxy
          args: ["\${{HOST}}"]
---
`;

describe('parseManifest', () => {
    it('finds the variables per container and every placeholder once', () => {
        const {environmentVariables, stringReplacements} = parseManifest(MANIFEST);
        expect(environmentVariables.map(v => `${v.serviceName}:${v.key}`)).toEqual(['web|app:MODE', 'web|app:HOST', 'web|init:MODE']);
        expect(stringReplacements).toEqual([{key: '${{HOST}}', value: '${{HOST}}', serviceName: '$'}]);
    });

    it('accepts an empty manifest', () => {
        expect(parseManifest('')).toEqual({environmentVariables: [], stringReplacements: []});
    });
});

describe('kubernetesServiceOptions', () => {
    it('creates options for marked variables with their value as default', () => {
        const environmentVariables = parseManifest(MANIFEST).environmentVariables.map((v, i) => ({...v, isServiceOption: i === 0}));
        const categories = kubernetesServiceOptions({environmentVariables, stringReplacements: []}, []);
        expect(categories).toHaveLength(1);
        expect(categories[0].serviceOptions).toMatchObject([{relation: 'web|app', key: 'MODE', defaultValue: 'run'}]);
    });

    it('keeps options that exist and marks their variables', () => {
        const stringReplacements = parseManifest(MANIFEST).stringReplacements;
        const [category] = kubernetesServiceOptions({stringReplacements: stringReplacements.map(v => ({...v, isServiceOption: true}))}, []);
        category.serviceOptions[0].name = 'Host name';
        const marked = markOptions(stringReplacements, [category], 'STRING_REPLACE');
        expect(marked[0].isServiceOption).toBe(true);
        expect(kubernetesServiceOptions({stringReplacements: marked}, [category])[0].serviceOptions[0].name).toBe('Host name');
    });
});
