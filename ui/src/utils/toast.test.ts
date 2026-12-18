import {beforeEach, describe, expect, it, vi} from 'vitest';

const open = vi.fn();
const clear = vi.fn();
vi.mock('vue-toast-notification', () => ({useToast: () => ({open, clear})}));

import {escapeHtml, useToast} from './toast';

const payload = '<img src=x onerror="alert(1)">Device & \'1\'';
const escaped = '&lt;img src=x onerror=&quot;alert(1)&quot;&gt;Device &amp; &#39;1&#39;';

describe('escapeHtml', () => {
  it('escapes HTML special characters', () => {
    expect(escapeHtml(payload)).toBe(escaped);
  });

  it('turns non-strings into text', () => {
    expect(escapeHtml(undefined)).toBe('');
    expect(escapeHtml(null)).toBe('');
    expect(escapeHtml(42)).toBe('42');
  });
});

describe('useToast', () => {
  beforeEach(() => {
    open.mockReset();
    clear.mockReset();
  });

  it.each(['success', 'error', 'info', 'warning', 'default'] as const)('%s escapes the message and keeps options', (type) => {
    useToast()[type](payload, {duration: 1000});
    expect(open).toHaveBeenCalledWith({duration: 1000, message: escaped, type});
  });

  it('open escapes a string message', () => {
    useToast().open(payload);
    expect(open).toHaveBeenCalledWith({message: escaped});
  });

  it('open escapes the message of an options object', () => {
    useToast().open({message: payload, type: 'error', dismissible: true});
    expect(open).toHaveBeenCalledWith({message: escaped, type: 'error', dismissible: true});
  });

  it('a type in the options does not override the method', () => {
    useToast().error('x', {type: 'success'});
    expect(open).toHaveBeenCalledWith({message: 'x', type: 'error'});
  });

  it('clear is passed through', () => {
    useToast().clear();
    expect(clear).toHaveBeenCalled();
  });
});
