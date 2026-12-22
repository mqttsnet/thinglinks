<template>
  <CollapseItem :name="$t('ui.style')" :expanded="true">
    <SettingItemBox :name="$t('ui.direction')">
      <SettingItem >
        <n-space>
          <n-switch v-model:value="optionData.reverse" size="small" />
          <n-text>{{ $t('ui.reverseOn') }}</n-text>
        </n-space>
      </SettingItem>
    </SettingItemBox>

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
