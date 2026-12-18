// Flat config (ESLint 9+), replaces the former .eslintrc.js that ESLint no longer reads.
import pluginVue from 'eslint-plugin-vue'
import pluginVuetify from 'eslint-plugin-vuetify'
import { configureVueProject, defineConfigWithVueTs, vueTsConfigs } from '@vue/eslint-config-typescript'

// The UI mixes JavaScript and TypeScript components
configureVueProject({ scriptLangs: ['ts', 'js'] })

export default defineConfigWithVueTs(
  {
    ignores: ['src/api/*/client/**', 'vite/dist/**', 'dist/**'],
  },
  pluginVue.configs['flat/recommended'],
  pluginVuetify.configs['flat/recommended'],
  vueTsConfigs.recommended,
  {
    rules: {
      'no-console': 'off',
      'vue/valid-v-slot': 'warn',
      'vue/no-mutating-props': 'warn',
      // Parameters required by a signature but not used are marked with a leading underscore
      '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_', varsIgnorePattern: '^_', caughtErrorsIgnorePattern: '^_' }],
    },
  },
  {
    // vue-toast-notification renders messages as HTML; src/utils/toast.ts escapes them
    ignores: ['src/utils/toast.ts'],
    rules: {
      'no-restricted-imports': ['error', {
        paths: [{
          name: 'vue-toast-notification',
          importNames: ['useToast', 'default', 'ToastPlugin'],
          message: 'Use useToast from @/utils/toast, it escapes the message (the library renders it as HTML).',
        }],
      }],
    },
  },
)
