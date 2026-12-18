import {useToast as useLibraryToast} from "vue-toast-notification";
import type {ToastPluginApi, ToastProps, ToastPropsWithMessage} from "vue-toast-notification";

/**
 * vue-toast-notification renders the message with innerHTML. Toast texts often contain data from servers,
 * devices or notifications (names, error messages), so they are escaped here and always shown as plain text.
 * Always import useToast from this module, never from vue-toast-notification directly (enforced by ESLint).
 */
export function escapeHtml(value: unknown): string {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

export function useToast(globalProps: Partial<ToastProps> = {}): ToastPluginApi {
  const toast = useLibraryToast(globalProps);
  const open = (options: ToastPropsWithMessage | string) => {
    const props = typeof options === 'string' ? {message: options} : options;
    return toast.open({...props, message: escapeHtml(props.message)});
  };
  const withType = (type: ToastProps['type']) =>
    (message: string, options: ToastProps = {}) => open({...options, message, type});

  return {
    open,
    clear: () => toast.clear(),
    success: withType('success'),
    error: withType('error'),
    info: withType('info'),
    warning: withType('warning'),
    default: withType('default'),
  };
}
