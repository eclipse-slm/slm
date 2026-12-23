import { createI18n } from 'vue-i18n';
import {de, en} from "vuetify/locale";
import customizeMessages from "@/customization/customizeMessages";
import enMessages from "@/localisation/en.json";
import deMessages from "@/localisation/de.json";

type AreaMessages = Record<string, Record<string, unknown>>;

// Texts of one area each (localisation/<language>/<area>.json), available below the name of the area
const areas = {
    en: byArea(import.meta.glob<Record<string, unknown>>('@/localisation/en/*.json', {eager: true, import: 'default'})),
    de: byArea(import.meta.glob<Record<string, unknown>>('@/localisation/de/*.json', {eager: true, import: 'default'})),
};

function byArea(files: AreaMessages): AreaMessages {
    return Object.fromEntries(Object.entries(files).map(([path, texts]) => [path.replace(/^.*\/|\.json$/g, ''), texts]));
}

const messages = customizeMessages({
    en: {
        ...enMessages,
        ...areas.en,
        $vuetify: en,
    },
    de: {
        ...deMessages,
        ...areas.de,
        $vuetify: de,
    },
});

const instance  = createI18n({
    globalInjection: true,
    legacy: false,
    silentTranslationWarn: true,
    messages
});


export default instance;

export const i18n = instance.global;