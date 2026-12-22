import {describe, expect, it} from 'vitest';
import * as yup from 'yup';
import {required, rule} from './validation';

describe('rule', () => {
    it('reports every kind of missing value the same way', async () => {
        for (const value of ['', null, undefined]) {
            expect(await required(value)).toBe('Please fill in this field');
        }
        expect(await required('x')).toBe(true);
    });

    it('names the limits of a number', async () => {
        const port = rule(yup.number().integer().min(1).max(65536));
        expect(await port(0)).toBe('At least 1');
        expect(await port(70000)).toBe('At most 65536');
        expect(await port('abc')).toBe('Please enter a number');
        expect(await port(8080)).toBe(true);
    });

    it('keeps the message of rules without own text', async () => {
        expect(await rule(yup.string().test('own', 'Choose one', () => false))('x')).toBe('Choose one');
    });
});
