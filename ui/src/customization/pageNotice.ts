import type {Component} from 'vue';

/** Hook for consumers: a component above the content of every page, e.g. a warning; it stays when the page changes. */
const pageNotice: Component | undefined = undefined;

export default pageNotice as Component | undefined;
