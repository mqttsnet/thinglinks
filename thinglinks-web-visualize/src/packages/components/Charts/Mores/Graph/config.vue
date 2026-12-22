<template>
  <div>
    <CollapseItem :name="$t('ui.graphChart')" :expanded="true">
      <SettingItemBox :name="$t('ui.style')">
        <setting-item :name="$t('ui.layout')">
          <n-select v-model:value="graphConfig.layout" :options="GraphLayout" size="small" />
        </setting-item>
      </SettingItemBox>
      <SettingItemBox :name="$t('ui.label')">
        <setting-item :name="$t('ui.display')">
          <n-select v-model:value="graphConfig.label.show" :options="LabelSwitch" size="small" />
        </setting-item>
        <setting-item :name="$t('ui.position')">
          <n-select v-model:value="graphConfig.label.position" :options="LabelPosition" size="small" />
        </setting-item>
      </SettingItemBox>
      <SettingItemBox :name="$t('ui.line')">
        <SettingItem :name="$t('ui.curve')">
        <!-- 需要输入两位的小数才会变化 -->
          <n-input-number
          v-model:value="optionData.series[0].lineStyle.curveness"
          :min="0"
          :step="0.01"
          :placeholder="$t('ui.curveness')"
          size="small"
        ></n-input-number>
        </SettingItem>
      </SettingItemBox>
      <SettingItemBox :name="$t('ui.legend')">
        <SettingItem :name="$t('ui.color')">
          <n-color-picker
            size="small"
            :modes="['hex']"
            v-model:value="optionData.legend.textStyle.color"
        ></n-color-picker>
        </SettingItem>
        <SettingItem :name="$t('ui.text')">
          <n-input-number v-model:value="optionData.legend.textStyle.fontSize" :min="0" :step="1" size="small" :placeholder="$t('ui.textSize')">
          </n-input-number>
        </SettingItem>
      </SettingItemBox>
    </CollapseItem>
  </div>
</template>

<script setup lang="ts">
import { PropType, computed } from 'vue'
import { CollapseItem, SettingItemBox, SettingItem } from '@/components/Pages/ChartItemSetting'
import { option, GraphLayout, LabelSwitch, LabelPosition } from './config'
import { GlobalThemeJsonType } from '@/settings/chartThemes/index'

const props = defineProps({
  optionData: {
    type: Object as PropType<typeof option & GlobalThemeJsonType>,
    required: true
  }
})

const graphConfig = computed<typeof option.series[0]>(() => {
  return props.optionData.series[0]
})
</script>
