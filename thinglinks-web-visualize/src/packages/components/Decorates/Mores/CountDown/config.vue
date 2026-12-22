<template>
  <collapse-item :name="$t('ui.countdown')" expanded>
    <setting-item-box :name="$t('ui.content')" alone>
      <setting-item :name="$t('ui.timerSeconds')">
        <n-input-number
          v-model:value="optionData.dataset"
          size="small"
          :min="0"
          :disabled="optionData.useEndDate"
        ></n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.endDate')">
        <n-date-picker v-model:value="optionData.endDate" type="datetime" :disabled="!optionData.useEndDate" />
      </setting-item>
      <setting-item>
        <n-checkbox v-model:checked="optionData.useEndDate" size="small">{{ $t('ui.useEndDate') }}</n-checkbox>
      </setting-item>
    </setting-item-box>

    <setting-item-box :name="$t('ui.style')">
      <setting-item :name="$t('ui.variant')">
        <n-select
          v-model:value="optionData.style"
          size="small"
          :options="[
            // i18n-ignore 样式取值随项目数据保存
            { label: $t('ui.countdownUnits'), value: '时分秒' },
            // i18n-ignore 样式取值随项目数据保存
            { label: $t('ui.countdownColon'), value: '冒号' }
          ]"
        ></n-select>
      </setting-item>
      <setting-item>
        <n-checkbox v-model:checked="optionData.showDay" size="small">{{ $t('ui.showDays') }}</n-checkbox>
      </setting-item>
    </setting-item-box>
  </collapse-item>

  <collapse-item :name="$t('ui.flipper')" expanded>
    <setting-item-box :name="$t('ui.style')">
      <setting-item :name="$t('ui.width')">
        <n-input-number v-model:value="optionData.flipperWidth" size="small" :min="1"></n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.height')">
        <n-input-number v-model:value="optionData.flipperHeight" size="small" :min="1"></n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.gap')">
        <n-input-number v-model:value="optionData.flipperGap" size="small" :min="0"></n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.radius')">
        <n-input-number v-model:value="optionData.flipperRadius" size="small" :min="0"></n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.backgroundShort')">
        <n-color-picker
          size="small"
          :show-alpha="false"
          :modes="['hex']"
          v-model:value="optionData.flipperBgColor"
        ></n-color-picker>
      </setting-item>
      <setting-item :name="$t('ui.textColorShort')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="optionData.flipperTextColor"></n-color-picker>
      </setting-item>
    </setting-item-box>

    <setting-item-box :name="$t('ui.behavior')">
      <setting-item :name="$t('ui.animation')">
        <n-select
          v-model:value="optionData.flipperType"
          size="small"
          :options="[
            { label: $t('ui.flipDown'), value: 'down' },
            { label: $t('ui.flipUp'), value: 'up' }
          ]"
        ></n-select>
      </setting-item>
      <setting-item :name="$t('ui.flipSpeed')">
        <n-input-number
          v-model:value="optionData.flipperSpeed"
          size="small"
          :min="100"
          :max="900"
          :step="100"
        ></n-input-number>
      </setting-item>
    </setting-item-box>
  </collapse-item>
</template>
<script setup lang="ts">
import { PropType } from 'vue'
import { CollapseItem, SettingItemBox, SettingItem } from '@/components/Pages/ChartItemSetting'
import { OptionType } from './config'

defineProps({
  optionData: {
    type: Object as PropType<OptionType>,
    required: true
  }
})
</script>
