<template>
  <CollapseItem :name="$t('ui.line')" :expanded="true">
    <SettingItemBox
      :name="$t('ui.colorDashN', [index + 1])"
      v-for="(item, index) in optionData.colors"
      :key="index"
    >
      <SettingItem :name="$t('ui.color')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="optionData.colors[index]"
        ></n-color-picker>
      </SettingItem>
      <SettingItem>
        <n-button
          size="small"
          @click="optionData.colors[index] = option.colors[index]"
        >
          {{ $t('ui.restoreDefault') }}
        </n-button>
      </SettingItem>
    </SettingItemBox>
    <SettingItemBox :name="$t('ui.detail')">
      <SettingItem :name="$t('ui.lineHeightPx')">
        <n-input-number
          size="small"
          v-model:value="optionData.lineHeight"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.endLength')">
        <n-input-number
          size="small"
          v-model:value="optionData.endWidth"
        ></n-input-number>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>

  <CollapseItem :name="$t('ui.animation')" :expanded="true">
    <SettingItemBox :name="$t('ui.speedSeconds')">
      <SettingItem>
        <n-input-number
          v-model:value="optionData.dur"
          size="small"
          :step="0.5"
          :min="0.5"
        ></n-input-number>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
</template>

<script setup lang="ts">
import { PropType } from 'vue'
import {
  CollapseItem,
  SettingItemBox,
  SettingItem
} from '@/components/Pages/ChartItemSetting'
import { option } from './config'

const props = defineProps({
  optionData: {
    type: Object as PropType<typeof option>,
    required: true
  }
})
</script>
