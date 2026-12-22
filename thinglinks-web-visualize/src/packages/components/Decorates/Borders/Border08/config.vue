<template>
  <CollapseItem :name="$t('ui.border')" :expanded="true">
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
  </CollapseItem>
  <CollapseItem :name="$t('ui.animation')" :expanded="true">
    <SettingItemBox :name="$t('ui.settings')">
      <SettingItem :name="$t('ui.speedSeconds')">
        <n-input-number
          v-model:value="optionData.dur"
          size="small"
          :step="0.5"
          :min="0.5"
        ></n-input-number>
      </SettingItem>
      <SettingItem>
        <n-space>
          <n-switch size="small" v-model:value="optionData.reverse" />
          <n-text>{{ $t('ui.reverseOn') }}</n-text>
        </n-space>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
  <CollapseItem :name="$t('ui.background')" :expanded="true">
    <SettingItemBox :name="$t('ui.color')">
      <SettingItem>
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="optionData.backgroundColor"
        ></n-color-picker>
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
