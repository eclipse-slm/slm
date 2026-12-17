import {describe, expect, it} from 'vitest';
import {versionChangeDependencyWarnings} from './offeringDependencies';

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
