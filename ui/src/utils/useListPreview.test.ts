// @vitest-environment jsdom
import {ref} from 'vue';
import {beforeEach, describe, expect, it, vi} from 'vitest';

const {push, narrow} = vi.hoisted(() => ({push: vi.fn(), narrow: {value: false}}));
vi.mock('vue-router', () => ({useRouter: () => ({push})}));
vi.mock('@/app/useBreakpoints', () => ({useBreakpoints: () => ({narrow})}));

import {useListPreview} from './useListPreview';

const rows = ref<{id: string}[]>([]);
const list = () => useListPreview<{id: string}>({
  rows: () => rows.value, key: ({id}) => id, path: ({id}) => `/things/${id}`, activeRow: '.active',
});

beforeEach(() => {
  push.mockClear();
  narrow.value = false;
  rows.value = [{id: 'a'}, {id: 'b'}, {id: 'c'}];
});

describe('useListPreview', () => {
  it('opens a row, changes to another one and closes with the second click', () => {
    const {preview, open} = list();
    expect(preview.value).toBeUndefined();
    open(rows.value[0]);
    expect(preview.value?.id).toBe('a');
    open(rows.value[1]);
    expect(preview.value?.id).toBe('b');
    open(rows.value[1]);
    expect(preview.value).toBeUndefined();
    expect(push).not.toHaveBeenCalled();
  });

  it('steps through the shown rows and stops at the ends', () => {
    const {preview, first, last, open, step, close} = list();
    open(rows.value[0]);
    expect([first.value, last.value]).toEqual([true, false]);
    step(-1);
    expect(preview.value?.id).toBe('a');
    step(1);
    step(1);
    expect(preview.value?.id).toBe('c');
    expect([first.value, last.value]).toEqual([false, true]);
    step(1);
    expect(preview.value?.id).toBe('c');
    close();
    expect(preview.value).toBeUndefined();
  });

  it('has no preview for a row that is no longer shown', () => {
    const {preview, open} = list();
    open(rows.value[2]);
    rows.value = [{id: 'a'}];
    expect(preview.value).toBeUndefined();
  });

  it('goes to the page on a narrow screen', () => {
    narrow.value = true;
    const {preview, open} = list();
    open(rows.value[1]);
    expect(push).toHaveBeenCalledWith('/things/b');
    expect(preview.value).toBeUndefined();
  });
});
