<template>
  <CollapseItem :name="$t('ui.content')" :expanded="true">
    <SettingItemBox :name="$t('ui.value')">
      <SettingItem :name="$t('ui.endValue')">
        <n-input-number
          v-model:value="optionData.dataset"
          size="small"
          :min="1"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.size')">
        <n-input-number
          v-model:value="optionData.numberSize"
          size="small"
          :min="1"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.precision')">
        <n-input-number
          v-model:value="optionData.precision"
          size="small"
          :min="0"
        ></n-input-number>
      </SettingItem>
      <SettingItem>
        <n-space>
          <n-switch v-model:value="optionData.showSeparator" size="small" />
          <n-text>{{ $t('ui.showSeparator') }}</n-text>
        </n-space>
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.value')">
      <SettingItem :name="$t('ui.prefix')">
        <n-input v-model:value="optionData.prefixText" size="small"></n-input>
      </SettingItem>
      <SettingItem :name="$t('ui.suffix')">
        <n-input v-model:value="optionData.suffixText" size="small"></n-input>
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.color')">
      <SettingItem :name="$t('ui.prefix')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="optionData.prefixColor"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.suffix')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="optionData.suffixColor"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.value')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="optionData.numberColor"
        ></n-color-picker>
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
  SettingItem,
} from '@/components/Pages/ChartItemSetting'
import { option } from './config'

const props = defineProps({
  optionData: {
    type: Object as PropType<typeof option>,
    required: true,
  },
})
</script>
