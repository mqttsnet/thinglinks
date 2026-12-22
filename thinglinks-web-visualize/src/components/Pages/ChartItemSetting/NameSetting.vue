<template>
  <setting-item-box :name="t('project.setting_name')" :alone="true">
    <n-input
      type="text"
      maxlength="30"
      minlength="1"
      :placeholder="t('project.setting_name_placeholder')"
      size="small"
      clearable
      show-count
      v-model:value="displayTitle"
      @focus="handleFocus"
      @blur="handleBlur"
    ></n-input>
  </setting-item-box>
</template>

<script setup lang="ts">
import { computed, PropType } from 'vue'
import { useI18n } from 'vue-i18n'
import { SettingItemBox } from '@/components/Pages/ChartItemSetting'
import { ConfigType } from '@/packages/index.d'
import { getComponentTitle } from '@/utils'

const { t } = useI18n()

const props = defineProps({
  chartConfig: {
    type: Object as PropType<ConfigType>,
    required: true
  },
})

// 没有改过名的组件保存的是多语键，输入框里显示当前语言的名称
const displayTitle = computed({
  get: () => getComponentTitle(props.chartConfig.title),
  set: (value: string) => {
    props.chartConfig.title = value
  }
})

let valueCatch = ''

const handleFocus = () => {
  valueCatch = props.chartConfig.title
}

const handleBlur = () => {
  if(!props.chartConfig.title.length) {
    window['$message'].warning(t('project.setting_name_min_length'))
    props.chartConfig.title = valueCatch 
  }
}
</script>
