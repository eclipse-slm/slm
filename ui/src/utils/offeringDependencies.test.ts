import {describe, expect, it} from 'vitest';
import {removalDependencyWarnings, versionChangeDependencyWarnings} from './offeringDependencies';

describe('versionChangeDependencyWarnings', () => {
    it('returns the messages of the violations', async () => {
        const api = {
            checkServiceInstanceVersionChangeDependencies: async () => ({
                data: [{message: 'agent needs model server >=2.0.0'}, {message: ''}],
            }),
        };
        await expect(versionChangeDependencyWarnings(api, 'i', 'v')).resolves.toEqual(['agent needs model server >=2.0.0']);
    });

    it('returns no warnings if the check fails', async () => {
        const api = {
            checkServiceInstanceVersionChangeDependencies: async () => {
                throw new Error('404');
            },
        };
        await expect(versionChangeDependencyWarnings(api, 'i', 'v')).resolves.toEqual([]);
    });
});

describe('removalDependencyWarnings', () => {
    it('returns the messages of the violations', async () => {
        const api = {
            checkServiceInstanceRemovalDependencies: async () => ({
                data: [{message: 'agent needs this model server'}, {message: ''}],
            }),
        };
        await expect(removalDependencyWarnings(api, 'i')).resolves.toEqual(['agent needs this model server']);
    });

    it('returns no warnings if the check fails', async () => {
        const api = {
            checkServiceInstanceRemovalDependencies: async () => {
                throw new Error('404');
            },
        };
        await expect(removalDependencyWarnings(api, 'i')).resolves.toEqual([]);
    });
});
