import * as yup from "yup";

var serviceOptionMixin = {
    methods: {
        /**
         * @param definitionMode in the wizard 'required' means that whoever orders has to give a value, the default
         *                       value itself stays optional there
         */
        getValidationRulesForServiceOption (serviceOption, definitionMode = false) {
            // yup schemas are immutable: required() returns a new schema
            // Values the backend fills in (generated UUIDs, system/deployment variables) and options the user cannot
            // edit cannot be required from whoever orders
            const filledByBackend = ['AUTO_GENERATED_UUID', 'SYSTEM_VARIABLE', 'DEPLOYMENT_VARIABLE']
                .includes(serviceOption.valueType);
            const isRequired = serviceOption.required && !definitionMode && serviceOption.editable !== false
                && !filledByBackend;
            let rule = yup.string();

            switch (serviceOption.optionType) {
                case 'ENVIRONMENT_VARIABLE':
                case 'LABEL':
                    // Nothing to do, will be handled in next switch
                    break;

                case 'PORT':
                    rule = yup.number().integer().min(1).max(65536);
                    if (isRequired) {
                        rule = rule.required();
                    }
                    return rule;

                case 'VOLUME':
                    // No format check: volumes are host paths as well as named volumes
                    rule = yup.string();
                    if (isRequired) {
                        rule = rule.required();
                    }
                    return rule;

                default:
                    break;
            }

            switch (serviceOption.valueType) {
                case 'STRING':
                case 'PASSWORD':
                case 'BOOLEAN':
                case 'ENUM':
                case 'AUTO_GENERATED_UUID':
                    break;

                case 'EMAIL':
                    rule = yup.string().email();
                    break;

                case 'NUMBER':
                    rule = yup.number();
                    break;

                case 'DECIMAL':
                    rule = yup.number();
                    break;

                case 'INTEGER':
                    rule = yup.number().integer();
                    break;

                case 'IP':
                    rule = yup.string().ipv4();
                    break;

                default:
                    break;
            }

            if (isRequired) {
                rule = rule.required();
            }

            return rule;
        },
    },
}

export { serviceOptionMixin }
