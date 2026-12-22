import {describe, expect, it} from 'vitest';
import {optionValues, toTargets} from './orderTargets';

describe('toTargets', () => {
    it('lists every resource once with its first capability, clusters last', () => {
        expect(toTargets([
            {resourceId: 'c', capabilityServiceId: 'k3s', cluster: true},
            {resourceId: 'a', capabilityServiceId: 'docker', cluster: false},
            {resourceId: 'a', capabilityServiceId: 'swarm', cluster: false},
            {capabilityServiceId: 'nothing'},
        ])).toEqual([
            {id: 'a', capabilityServiceId: 'docker', cluster: false},
            {id: 'c', capabilityServiceId: 'k3s', cluster: true},
        ]);
    });
});

describe('optionValues', () => {
    it('addresses options by relation and key', () => {
        const version = {serviceOptionCategories: [
            {serviceOptions: [{relation: '', key: 'PORT', defaultValue: 80}]},
            {serviceOptions: [{relation: 'web', key: 'USER', defaultValue: 'admin'}]},
        ]};
        expect(optionValues(version as never)).toEqual([
            {serviceOptionId: 'PORT', value: 80},
            {serviceOptionId: 'web|USER', value: 'admin'},
        ]);
    });
});
