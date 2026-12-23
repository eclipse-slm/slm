import {parseAllDocuments} from 'yaml';
import type {ServiceOption, ServiceOptionCategory} from './serviceOfferingVersionWizard';

export interface ManifestVariable {
    key: string;
    value?: string;
    serviceName: string;
    isServiceOption?: boolean;
}

/** Relation of the placeholders `${{NAME}}`, which are replaced in the whole manifest. */
const STRING_REPLACEMENT = '$';

function unique(variables: ManifestVariable[]): ManifestVariable[] {
    return variables.filter((variable, index) =>
        variables.findIndex(other => other.key === variable.key && other.serviceName === variable.serviceName) === index);
}

/** Environment variables of the (init) containers of all deployments and the placeholders `${{NAME}}` of a manifest. */
export function parseManifest(content?: string | null): {environmentVariables: ManifestVariable[], stringReplacements: ManifestVariable[]} {
    const environmentVariables = parseAllDocuments(content ?? '').flatMap(document => {
        const definition = document.toJSON();
        const spec = definition?.kind === 'Deployment' ? definition.spec?.template?.spec : undefined;
        return [...(spec?.containers ?? []), ...(spec?.initContainers ?? [])].flatMap(container =>
            (container?.env ?? []).map(({name, value}: {name: string, value?: string}) => ({
                key: name, value, serviceName: `${definition.metadata?.name}|${container.name}`,
            })));
    });
    const stringReplacements = (content?.match(/\${{.*}}/gm) ?? [])
        .map(match => ({key: match, value: match, serviceName: STRING_REPLACEMENT}));
    return {environmentVariables: unique(environmentVariables), stringReplacements: unique(stringReplacements)};
}

const optionsOfType = (categories: ServiceOptionCategory[] | undefined, optionType: string) =>
    (categories ?? []).flatMap(category => category.serviceOptions ?? []).filter(option => option.optionType === optionType);

/** Marks variables that are a service option already. */
export function markOptions(variables: ManifestVariable[], categories: ServiceOptionCategory[] | undefined, optionType: string): ManifestVariable[] {
    const options = optionsOfType(categories, optionType);
    return variables.map(variable => ({
        ...variable,
        isServiceOption: options.some(option => option.key === variable.key
            && (optionType === 'STRING_REPLACE' || option.relation === variable.serviceName)),
    }));
}

/** Service options of the marked variables; options that exist already keep what was set for them. */
export function kubernetesServiceOptions(
    definition: {environmentVariables?: ManifestVariable[], stringReplacements?: ManifestVariable[]},
    categories: ServiceOptionCategory[] | undefined,
): ServiceOptionCategory[] {
    return ([
        [1, 'Environment Variables (common)', 'ENVIRONMENT_VARIABLE', definition.environmentVariables],
        [2, 'Environment Variables (string replacement)', 'STRING_REPLACE', definition.stringReplacements],
    ] as [number, string, string, ManifestVariable[] | undefined][]).map(([id, name, optionType, variables]) => ({
        id,
        name,
        serviceOptions: (variables ?? []).filter(variable => variable.isServiceOption).map((variable): ServiceOption =>
            optionsOfType(categories, optionType).find(option => option.relation === variable.serviceName && option.key === variable.key)
            ?? {
                relation: variable.serviceName,
                key: variable.key,
                name: variable.key,
                description: '',
                optionType,
                valueType: 'STRING',
                // The value of a placeholder is the placeholder itself, that is no default
                defaultValue: optionType === 'STRING_REPLACE' ? undefined : variable.value,
                required: false,
                editable: false,
            }),
    })).filter(category => category.serviceOptions.length > 0);
}
