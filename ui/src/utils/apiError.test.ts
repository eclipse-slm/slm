import {describe, expect, it} from 'vitest';
import {apiErrorMessage} from '@/utils/apiError';

const error = (data: unknown) => ({response: {data}});

describe('apiErrorMessage', () => {
    it('is the message of the service', () => {
        expect(apiErrorMessage(error('Group owns 2 devices'), 'x')).toBe('Group owns 2 devices');
        expect(apiErrorMessage(error({message: 'User owns edge-01'}), 'x')).toBe('User owns edge-01');
        expect(apiErrorMessage(error({detail: 'Too late'}), 'x')).toBe('Too late');
    });

    it('is the fallback if there is none', () => {
        expect(apiErrorMessage(new Error('Network Error'), 'x')).toBe('x');
        expect(apiErrorMessage(error('<html>502</html>'), 'x')).toBe('x');
        expect(apiErrorMessage(error({}), 'x')).toBe('x');
        expect(apiErrorMessage(undefined, 'x')).toBe('x');
    });
});
