import {computed, nextTick, ref} from 'vue';
import {useRouter} from 'vue-router';
import {useBreakpoints} from '@/app/useBreakpoints';

interface ListPreviewOptions<T> {
  /** The rows the list shows, in their order */
  rows: () => T[];
  key: (row: T) => string;
  /** Page of the object; opened instead of the preview if there is no room for it */
  path: (row: T) => string;
  /** Selector of the highlighted row, kept in sight when stepping */
  activeRow: string;
}

/** Preview beside a list (PreviewPanel): a click on a row opens it, a second click closes it. */
export function useListPreview<T>({rows, key, path, activeRow}: ListPreviewOptions<T>) {
  const router = useRouter();
  const {narrow} = useBreakpoints();
  const openKey = ref<string>();
  const index = computed(() => rows().findIndex(row => key(row) === openKey.value));
  // A row that is no longer shown, e.g. because of a filter, has no preview
  const preview = computed<T | undefined>(() => (narrow.value ? undefined : rows()[index.value]));
  const first = computed(() => index.value === 0);
  const last = computed(() => index.value === rows().length - 1);

  function open(row: T) {
    if (narrow.value) {
      void router.push(path(row));
    } else {
      openKey.value = openKey.value === key(row) ? undefined : key(row);
    }
  }

  function step(by: number) {
    const next = rows()[index.value + by];
    if (next) {
      openKey.value = key(next);
      void nextTick(() => document.querySelector(activeRow)?.scrollIntoView({block: 'nearest'}));
    }
  }

  function close() {
    openKey.value = undefined;
  }

  return {preview, first, last, open, step, close};
}
