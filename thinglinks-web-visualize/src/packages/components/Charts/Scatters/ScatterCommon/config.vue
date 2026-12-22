<template>
  <!-- Echarts 全局设置 -->
  <global-setting :optionData="optionData" :in-chart="true"></global-setting>

  <CollapseItem :name="$t('ui.scatterN', [index + 1])" expanded v-for="(item, index) in optionData.series" :key="index">
    <SettingItemBox :name="$t('ui.style')">
      <SettingItem :name="$t('ui.type')">
        <n-select
          v-model:value="item.type"
          size="small"
          :options="ScatterEffectTypeEnumList"
          :placeholder="$t('ui.select')"
        />
      </SettingItem>
      <SettingItem :name="$t('ui.size')">
        <n-input-number v-model:value="item.symbolSize" size="small" :min="1"></n-input-number>
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.markArea')">
      <SettingItem :name="$t('ui.strokeWidthHint')">
        <n-input-number v-model:value="item.markArea.itemStyle.borderWidth" size="small" :min="0"></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.symbol')">
        <n-select
          v-model:value="item.markArea.itemStyle.borderType"
          size="small"
          :options="axisConfig.splitLint.lineStyle.type"
          :placeholder="$t('ui.select')"
        />
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.point')">
      <SettingItem :name="$t('ui.shape')">
        <n-select
          v-model:value="item.markPoint.symbol"
          size="small"
          :options="SymbolEnumList"
          :placeholder="$t('ui.select')"
        />
      </SettingItem>
      <SettingItem :name="$t('ui.size')">
        <n-input-number v-model:value="item.markPoint.symbolSize" size="small" :min="0"></n-input-number>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
</template>

<script setup lang="ts">
import { PropType } from 'vue'
import { GlobalThemeJsonType } from '@/settings/chartThemes/index'
import { GlobalSetting, CollapseItem, SettingItemBox, SettingItem } from '@/components/Pages/ChartItemSetting'
import { option } from './config'
import { ScatterEffectTypeEnumList, SymbolEnumList } from '../shard'
import { axisConfig } from '@/packages/chartConfiguration/echarts/index'

// eslint-disable-next-line no-unused-vars
const props = defineProps({
  optionData: {
    type: Object as PropType<GlobalThemeJsonType & typeof option>,
    required: true
  }
})
</script>
