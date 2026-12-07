// Flat config (ESLint 9+), replaces the former .eslintrc.js that ESLint no longer reads.
import pluginVue from 'eslint-plugin-vue'
import pluginVuetify from 'eslint-plugin-vuetify'
import { defineConfigWithVueTs, vueTsConfigs } from '@vue/eslint-config-typescript'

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
    },
  },
)
