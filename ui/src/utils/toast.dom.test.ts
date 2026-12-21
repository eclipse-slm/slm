// @vitest-environment jsdom
import {afterEach, describe, expect, it, vi} from 'vitest';

// The real vue-toast-notification (no mock) renders the message with innerHTML. This checks the DOM that really
// results, so a hostname like <img src=x onerror=...> must show as text and create no element.
import {useToast} from './toast';

const payload = '<img src=x onerror="window.__toastXss=true"> <script>window.__toastXss=true</script>host&1';

afterEach(() => {
  document.body.innerHTML = '';
  delete (window as unknown as {__toastXss?: boolean}).__toastXss;
});

describe('useToast with the real library', () => {
  it.each(['success', 'error', 'info', 'warning', 'default'] as const)('%s shows the payload as text only', async (type) => {
    useToast({duration: 0})[type](payload);
    await vi.waitFor(() => expect(document.querySelector('.v-toast__text')).not.toBeNull());
    const text = document.querySelector('.v-toast__text') as HTMLElement;
    expect(text.querySelector('img, script')).toBeNull();
    expect(document.querySelector('img, script')).toBeNull();
    expect(text.textContent).toBe(payload);
    expect((window as unknown as {__toastXss?: boolean}).__toastXss).toBeUndefined();
  });
});
