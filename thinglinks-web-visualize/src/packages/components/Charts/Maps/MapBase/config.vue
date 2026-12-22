<template>
  <!-- Echarts 全局设置 -->
  <global-setting :optionData="optionData"></global-setting>
  <CollapseItem :name="$t('ui.map')" :expanded="true">
    <SettingItemBox :name="$t('ui.mapRegion')">
      <SettingItem :name="$t('ui.defaultChina')">
        <n-select
          size="small"
          v-model:value="mapRegion.adcode"
          :options="mapRegionOptions"
          value-field="adcode"
          label-field="name"
        />
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.areaColor')">
      <SettingItem :name="$t('ui.colorStart')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].itemStyle.areaColor.colorStops[0].color"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.colorEnd')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].itemStyle.areaColor.colorStops[1].color"
        ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
    <SettingItemBox :name="$t('ui.shadow')">
      <SettingItem :name="$t('ui.color')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].itemStyle.shadowColor"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.blurLevel')">
        <n-input-number
          v-model:value="seriesList[1].itemStyle.shadowBlur"
          :min="0"
          size="small"
          :placeholder="$t('ui.enterBlurLevel')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.offsetX')">
        <n-input-number
          v-model:value="seriesList[1].itemStyle.shadowOffsetX"
          size="small"
          :placeholder="$t('ui.enterOffsetX')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.offsetY')">
        <n-input-number
          v-model:value="seriesList[1].itemStyle.shadowOffsetY"
          size="small"
          :placeholder="$t('ui.enterOffsetY')"
        ></n-input-number>
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.geoName')">
      <SettingItem :name="$t('ui.show')">
        <n-space>
          <n-switch v-model:value="seriesList[1].label.show" size="small"></n-switch>
        </n-space>
      </SettingItem>
      <SettingItem :name="$t('ui.fontColor')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].label.color"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.fontSize')">
        <n-input-number
          v-model:value="seriesList[1].label.fontSize"
          :min="1"
          size="small"
          :placeholder="$t('ui.enterFontSize')"
        ></n-input-number>
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.hoverPreview')">
      <SettingItem :name="$t('ui.disable')">
        <n-space>
          <n-switch v-model:value="seriesList[1].emphasis.disabled" size="small"></n-switch>
        </n-space>
      </SettingItem>
      <SettingItem :name="$t('ui.color')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].emphasis.itemStyle.areaColor"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.fontSize')">
        <n-input-number
          v-model:value="seriesList[1].emphasis.label.fontSize"
          :min="1"
          size="small"
          :placeholder="$t('ui.enterFontSize')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.shadow')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].emphasis.itemStyle.shadowColor"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.borderSize')">
        <n-input-number
          v-model:value="seriesList[1].emphasis.itemStyle.borderWidth"
          :min="1"
          size="small"
          :placeholder="$t('ui.enterBorderSize')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.textColor')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].emphasis.label.color"
        ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
    
    <SettingItemBox :name="$t('ui.hoverTooltip')">
      <SettingItem :name="$t('ui.show')">
        <n-space>
          <n-switch v-model:value="seriesList[1].tooltip.show" size="small"></n-switch>
        </n-space>
      </SettingItem>
      <SettingItem :name="$t('ui.fontSize')">
        <n-input-number
          v-model:value="seriesList[1].tooltip.textStyle.fontSize"
          :min="1"
          size="small"
          :placeholder="$t('ui.enterFontSize')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.fontColor')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].tooltip.textStyle.color"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.bgColor')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].tooltip.backgroundColor"
        ></n-color-picker>
      </SettingItem>
    </SettingItemBox>
    <SettingItemBox :name="$t('ui.areaBorder')">
      <SettingItem :name="$t('ui.color')">
        <n-color-picker
          size="small"
          :modes="['hex']"
          v-model:value="seriesList[1].itemStyle.borderColor"
        ></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.widthSize')">
        <n-input-number
          v-model:value="seriesList[1].itemStyle.borderWidth"
          :min="1"
          size="small"
          :placeholder="$t('ui.enterBorderSize')"
        ></n-input-number>
      </SettingItem>
    </SettingItemBox>
    <SettingItemBox :name="$t('ui.other')" v-if="mapRegion.adcode === 'china'">
      <SettingItem>
        <n-checkbox v-model:checked="mapRegion.showHainanIsLands" size="small">{{ $t('ui.showSouthSea') }}</n-checkbox>
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
  <CollapseItem :name="$t('ui.marker')" :expanded="true">
    <SettingItemBox :name="$t('ui.style')">
      <SettingItem :name="$t('ui.size')">
        <n-input-number v-model:value="seriesList[0].symbolSize" size="small" :min="0"></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.color')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="seriesList[0].itemStyle.color"></n-color-picker>
      </SettingItem>
    </SettingItemBox>
      
    <SettingItemBox :name="$t('ui.text')">
      <SettingItem :name="$t('ui.show')">
        <n-space>
          <n-switch v-model:value="seriesList[0].label.show" size="small"></n-switch>
        </n-space>
      </SettingItem>
      <SettingItem :name="$t('ui.fontSize')">
        <n-input-number v-model:value="seriesList[0].label.fontSize" size="small" :min="0"></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.fontColor')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="seriesList[0].label.color"></n-color-picker>
      </SettingItem>
    </SettingItemBox>

    <SettingItemBox :name="$t('ui.ripple')">
      <SettingItem :name="$t('ui.rippleSize')">
        <n-input-number
          v-model:value="seriesList[0].rippleEffect.scale"
          :min="1"
          size="small"
          :placeholder="$t('ui.enterRippleSize')"
        ></n-input-number>
      </SettingItem>
      <SettingItem :name="$t('ui.rippleColor')">
        <n-color-picker size="small" :modes="['hex']" v-model:value="seriesList[0].rippleEffect.color"></n-color-picker>
      </SettingItem>
      <SettingItem :name="$t('ui.rippleBrush')">
        <n-select size="small" v-model:value="seriesList[0].rippleEffect.brushType" :options="rippleEffectOptions" />
      </SettingItem>
    </SettingItemBox>
  </CollapseItem>
</template>

<script setup lang="ts">
import { PropType, computed } from 'vue'
import { CollapseItem, SettingItemBox, SettingItem } from '@/components/Pages/ChartItemSetting'
import { GlobalThemeJsonType } from '@/settings/chartThemes/index'
import { GlobalSetting } from '@/components/Pages/ChartItemSetting'
import { ref } from 'vue'
import mapChinaJson from './mapGeojson/china.json'

const mapRegionOptions = ref([
  {
    adcode: 'china',
    name: window['$t']('ui.china')
  }
])

const rippleEffectOptions = ref([
  {
    value: 'fill',
    label: window['$t']('ui.fill')
  },
  {
    value: 'stroke',
    label: window['$t']('ui.stroke')
  }
])

const props = defineProps({
  optionData: {
    type: Object as PropType<GlobalThemeJsonType>,
    required: true
  }
})

const initMapRegionOptions = () => {
  mapChinaJson.features.forEach((element: any) => {
    if (element.properties.name) {
      mapRegionOptions.value.push({ ...element.properties })
    }
  })
}
initMapRegionOptions()

const seriesList = computed(() => {
  return props.optionData.series
})

const mapRegion = computed(() => {
  return props.optionData.mapRegion
})
</script>
