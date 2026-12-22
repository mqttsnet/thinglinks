<template>
  <!-- 遍历 seriesList -->
  <CollapseItem v-for="(item, index) in config.series" :key="index" :name="$t('ui.ring')" :expanded="true">
    <SettingItemBox :name="$t('ui.data')">
      <SettingItem :name="$t('ui.value')">
        <n-input-number
          v-model:value="config.dataset"
          :min="0"
          :max="1"
          :step="0.01"
          size="small"
          :placeholder="$t('ui.value')"
        >
        </n-input-number>
      </SettingItem>
    </SettingItemBox>
    <!-- Echarts 全局设置 -->
    <SettingItemBox :name="$t('ui.progressBar')">
      <SettingItem :name="$t('ui.color')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="item.data[0].itemStyle.color"></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.shadowBlurLevel')">
        <n-input-number
          v-model:value="item.data[0].itemStyle.shadowBlur"
          :min="0"
          :max="50"
          :step="1"
          size="small"
          :placeholder="$t('ui.shadowBlurLevel')"
        >
        </n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.shadowColor')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="item.data[0].itemStyle.shadowColor"
        ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
    <!-- 中心标题 -->
    <SettingItemBox v-if="config.title" :name="$t('ui.title')">
      <SettingItem :name="$t('ui.color')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="config.title.textStyle.color"></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.fontSize')">
        <n-input-number
          v-model:value="config.title.textStyle.fontSize"
          :min="0"
          :step="1"
          size="small"
          :placeholder="$t('ui.fontSize')"
        >
        </n-input-number>
      </SettingItem>
    </SettingItemBox>
    <!-- 其他样式 -->
    <SettingItemBox :name="$t('ui.railStyle')">
      <SettingItem :name="$t('ui.color')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="item.data[1].itemStyle.color"></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.shadowBlurLevel')">
        <n-input-number
          v-model:value="item.data[1].itemStyle.shadowBlur"
          :min="0"
          :step="1"
          size="small"
          :placeholder="$t('ui.shadowBlurLevel')"
        >
        </n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.shadowColor')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="item.data[1].itemStyle.shadowColor"
        ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
</template>

<script setup lang="ts">
import { PropType, computed } from 'vue'
// 以下是封装的设置模块布局组件，具体效果可在官网查看
import { CollapseItem, SettingItemBox, SettingItem } from '@/components/Pages/ChartItemSetting'
import { GlobalThemeJsonType } from '@/settings/chartThemes'

const props = defineProps({
  optionData: {
    type: Object as PropType<GlobalThemeJsonType>,
    required: true
  }
})

const config = computed(() => {
  return props.optionData
})
</script>
