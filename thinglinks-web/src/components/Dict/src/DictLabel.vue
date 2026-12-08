<script setup lang="ts">
  import { computed } from 'vue';
  import { Badge, Tag } from 'ant-design-vue';
  import { Icon } from '/@/components/Icon';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useDict } from './useDict';

  const props = defineProps({
    dictType: { type: String, default: '' },
    dictValue: { type: [String, Number, Boolean, Array], default: undefined },
    defaultValue: String,
    icon: { type: Boolean, default: true },
  });
  const { selectedOptions } = useDict();
  const { t } = useI18n();
  const statuses = ['error', 'success', 'warning', 'processing'] as const;

  const items = computed(() =>
    selectedOptions(props.dictType, props.dictValue).map((option) => {
      const cssClass = option.cssClass ?? '';
      const tag = /^tag ([^ ]*)/.exec(cssClass);
      return {
        option,
        isTag: !!tag,
        color: tag?.[1],
        isBadge: cssClass.startsWith('badge '),
        status: statuses.find((status) => cssClass.includes(` ${status}`)) ?? 'default',
      };
    }),
  );
</script>

<template>
  <span v-if="items.length === 0" class="dict-label">{{ defaultValue ?? t('未知') }}</span>
  <span v-for="{ option, isTag, color, isBadge, status } in items" :key="option.id ?? option.key" class="dict-label">
    <Tag v-if="isTag" :title="option.name" :color="color">
      <Icon v-if="icon && option.icon" :icon="option.icon" class="pr-1" />{{ option.name }}
    </Tag>
    <template v-else-if="isBadge">
      <Icon v-if="icon && option.icon" :icon="option.icon" class="pr-1" />
      <Badge :title="option.name" :text="option.name" :status="status" />
    </template>
    <span v-else :title="option.name" :class="option.cssClass" :style="option.cssStyle">
      <Icon v-if="icon && option.icon" :icon="option.icon" class="pr-1" />{{ option.name }}
    </span>
  </span>
</template>

<style scoped>
  .dict-label {
    padding-inline: 2px;
  }
</style>
