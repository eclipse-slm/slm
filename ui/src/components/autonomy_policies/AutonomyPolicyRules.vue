<template>
  <div class="policy-rules">
    <section>
      <h3>{{ t('policies.appliesTo') }}</h3>
      <dl>
        <template
          v-for="(names, kind) in scope"
          :key="kind"
        >
          <template v-if="names.length > 0">
            <dt>{{ t(`policies.scope.${kind}`) }}</dt>
            <dd>{{ names.join(', ') }}</dd>
          </template>
        </template>
      </dl>
      <p
        v-if="scopeSize(policy.spec) === 0"
        class="text-muted"
      >
        {{ t('policies.noScope') }}
      </p>
    </section>
    <section>
      <h3>{{ t('policies.rules') }}</h3>
      <ul>
        <li
          v-for="rule in policyRules(policy.spec)"
          :key="rule"
        >
          {{ rule }}
        </li>
      </ul>
    </section>
  </div>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {AutonomyPolicy} from "@/api/service-management/client";
import {policyRules} from "@/components/autonomy_policies/autonomyPolicyFormat";
import {usePolicyNames} from "@/components/autonomy_policies/usePolicyNames";
import {scopeSize} from "@/stores/autonomyPoliciesStore";

/** What a policy covers and allows, in words. */
const props = defineProps<{ policy: AutonomyPolicy }>();

const {t} = useI18n();
const {scopeNames} = usePolicyNames();
const scope = computed(() => scopeNames(props.policy.spec));
</script>

<style scoped lang="scss">
.policy-rules {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr));
  gap: 20px;

  h3 { margin-bottom: 8px; font-size: 14px; font-weight: 600; color: rgb(var(--v-theme-heading)); }
  ul { margin: 0; padding-left: 1.2em; }
  li + li { margin-top: 4px; }

  dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 6px 16px; margin: 0; }
  dt { color: rgb(var(--v-theme-muted)); }
  dd { margin: 0; overflow-wrap: anywhere; }
}
</style>
