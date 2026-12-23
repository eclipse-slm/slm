import * as yup from 'yup';
import {i18n} from '@/utils/i18n';

const KEYS: Record<string, string> = {
    nullable: 'required', optionality: 'required', required: 'required',
    typeError: 'number', integer: 'integer', min: 'min', max: 'max', email: 'email', ipv4: 'ip', matches: 'characters',
};

/** vee-validate rule for a yup schema with the message in the language of the user. */
export function rule(schema: yup.Schema) {
    return async (value: unknown): Promise<true | string> => {
        try {
            await schema.validate(value);
            return true;
        } catch (e) {
            const {type, params, message} = e as yup.ValidationError;
            const key = KEYS[type ?? ''];
            return key ? i18n.t(`catalog.validation.${key}`, {min: params?.min, max: params?.max}) : message;
        }
    };
}

export const required = rule(yup.string().required());
