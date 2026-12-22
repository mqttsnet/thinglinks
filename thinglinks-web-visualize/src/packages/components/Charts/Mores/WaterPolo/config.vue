<template>
  <CollapseItem
    v-for="(item, index) in seriesList"
    :key="index"
    :name="$t('ui.waterPolo')"
    :expanded="true"
  >
    <SettingItemBox :name="$t('ui.content')">
      <SettingItem :name="$t('ui.value')">
        <n-input-number
          v-model:value="item.data[0]"
          :min="0"
          :step="0.01"
          size="small"
          :placeholder="$t('ui.waterPoloValue')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.shape')">
        <n-select v-model:value="item.shape" :options="shapes" :placeholder="$t('ui.selectShape')" />
      </SettingItem>
      <SettingItem :name="$t('ui.text')">
        <n-input-number v-model:value="item.label.normal.textStyle.fontSize" :min="0" :step="1" size="small" :placeholder="$t('ui.textSize')">
        </n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.color1')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="item.color[0].colorStops[0].color"
      ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.color2')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="item.color[0].colorStops[1].color"
      ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
    <SettingItemBox :name="$t('ui.background')" :alone="true">
      <SettingItem>
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="item.backgroundStyle.color"
        ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
</template>

<script setup lang="ts">
import { PropType, computed } from 'vue'
import { option, shapes } from './config'
import {
  CollapseItem,
  SettingItemBox,
  SettingItem,
} from '@/components/Pages/ChartItemSetting'

const props = defineProps({
  optionData: {
    type: Object as PropType<typeof option>,
    required: true,
  },
})

const seriesList = computed(() => {
  return props.optionData.series
})
</script>
