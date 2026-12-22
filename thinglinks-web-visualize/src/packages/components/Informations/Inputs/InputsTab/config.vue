<template>
  <collapse-item :name="$t('ui.tabConfig')" :expanded="true">
    <setting-item-box :name="$t('ui.defaultValue')" :alone="true">
      <n-select size="small" v-model:value="optionData.tabType" :options="tabTypeOptions" />
    </setting-item-box>
  </collapse-item>
</template>

<script lang="ts" setup>
import { PropType } from 'vue'
import { CollapseItem, SettingItemBox } from '@/components/Pages/ChartItemSetting'
import { option } from './config'

defineProps({
  optionData: {
    type: Object as PropType<typeof option>,
    required: true
  }
})

const tabTypeOptions = [
  {
    label: window['$t']('ui.line'),
    value: 'bar'
  },
  {
    label: window['$t']('ui.segment'),
    value: 'segment'
  }
]
</script>
