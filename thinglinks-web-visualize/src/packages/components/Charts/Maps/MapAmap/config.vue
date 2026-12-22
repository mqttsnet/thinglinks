<template>
  <collapse-item :name="$t('ui.basic')" :expanded="true">
    <setting-item-box :name="$t('ui.mapLanguage')" :alone="true">
      <setting-item>
        <n-select size="small" v-model:value="optionData.mapOptions.lang" :options="langOptions" />
      </setting-item>
    </setting-item-box>
    <setting-item-box name="Key" :alone="true">
      <setting-item :name="$t('ui.amapOwnKey')">
        <n-input v-model:value="optionData.mapOptions.amapKey" size="small"></n-input>
      </setting-item>
    </setting-item-box>
    <setting-item-box :name="$t('ui.mapStyleId')" :alone="true">
      <setting-item>
        <n-input size="small" v-model:value="optionData.mapOptions.amapStyleKeyCustom" />
      </setting-item>
    </setting-item-box>
  </collapse-item>
  <collapse-item :name="$t('ui.map')" :expanded="true">
    <setting-item-box :name="$t('ui.theme')">
      <setting-item>
        <n-select size="small" v-model:value="optionData.mapOptions.amapStyleKey" :options="themeOptions" />
      </setting-item>
    </setting-item-box>
    <setting-item-box :name="$t('ui.content')" :alone="true">
      <n-checkbox-group v-model:value="optionData.mapOptions.features">
        <n-space item-style="display: flex;">
          <n-checkbox :value="item.value" :label="item.label" v-for="(item, index) in featuresOptions" :key="index" />
        </n-space>
      </n-checkbox-group>
    </setting-item-box>
    <setting-item-box :name="$t('ui.position')">
      <setting-item :name="$t('ui.longitude')">
        <n-input-number v-model:value="optionData.mapOptions.amapLon" :show-button="false" size="small">
          <template #suffix>°</template>
        </n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.latitude')">
        <n-input-number v-model:value="optionData.mapOptions.amapLat" :show-button="false" size="small">
          <template #suffix>°</template>
        </n-input-number>
      </setting-item>
      <setting-item :name="$t('ui.initialZoom')">
        <n-input-number v-model:value="optionData.mapOptions.amapZindex" :min="0" size="small"></n-input-number>
      </setting-item>
    </setting-item-box>
    <setting-item-box :name="$t('ui.mode')" :alone="true">
      <setting-item>
        <n-radio-group v-model:value="optionData.mapOptions.viewMode" name="radiogroup">
          <n-space>
            <n-radio v-for="song in viewModeOptions" :key="song.value" :value="song.value">
              {{ song.label }}
            </n-radio>
          </n-space>
        </n-radio-group>
      </setting-item>
    </setting-item-box>
    <template v-if="optionData.mapOptions.viewMode === '3D'">
      <setting-item-box>
        <setting-item :name="$t('ui.skyColor')">
          <n-color-picker size="small" :modes="['hex']" v-model:value="optionData.mapOptions.skyColor"></n-color-picker>
        </setting-item>
        <setting-item :name="$t('ui.pitch')">
          <n-input-number v-model:value="optionData.mapOptions.pitch" :min="0" :max="83" size="small"></n-input-number>
        </setting-item>
      </setting-item-box>
    </template>
  </collapse-item>
  <collapse-item :name="$t('ui.marker')" :expanded="true">
    <setting-item-box :name="$t('ui.style')">
      <setting-item :name="$t('ui.type')">
        <n-select size="small" v-model:value="optionData.mapOptions.mapMarkerType" :options="MarkerOptions" />
      </setting-item>
      <setting-item :name="$t('ui.color')">
        <n-color-picker v-model:value="optionData.mapOptions.marker.fillColor" size="small"></n-color-picker>
      </setting-item>
    </setting-item-box>
  </collapse-item>
</template>

<script setup lang="ts">
import { PropType } from 'vue'
import { option, MarkerEnum, ThemeEnum, LangEnum, ViewModeEnum, FeaturesEnum } from './config'
import { CollapseItem, SettingItemBox, SettingItem } from '@/components/Pages/ChartItemSetting'

defineProps({
  optionData: {
    type: Object as PropType<typeof option>,
    required: true
  }
})

const themeOptions = [
  {
    value: ThemeEnum.NORMAL,
    label: window['$t']('ui.mapNormal')
  },
  {
    value: ThemeEnum.DARK,
    label: window['$t']('ui.mapDark')
  },
  {
    value: ThemeEnum.LIGHT,
    label: window['$t']('ui.mapLight')
  },
  {
    value: ThemeEnum.WHITES_MOKE,
    label: window['$t']('ui.mapWhitesmoke')
  },
  {
    value: ThemeEnum.FRESH,
    label: window['$t']('ui.mapFresh')
  },
  {
    value: ThemeEnum.GREY,
    label: window['$t']('ui.mapGrey')
  },
  {
    value: ThemeEnum.GRAFFITI,
    label: window['$t']('ui.mapGraffiti')
  },
  {
    value: ThemeEnum.MACARON,
    label: window['$t']('ui.mapMacaron')
  },
  {
    value: ThemeEnum.BLUE,
    label: window['$t']('ui.mapBlue')
  },
  {
    value: ThemeEnum.DARKBLUE,
    label: window['$t']('ui.mapDarkBlue')
  },
  {
    value: ThemeEnum.WINE,
    label: window['$t']('ui.mapWine')
  },
  {
    value: ThemeEnum.WEIXIN,
    label: window['$t']('ui.satellite')
  }
]

const langOptions = [
  {
    value: LangEnum.ZH_CN,
    label: window['$t']('ui.langZh')
  },
  {
    value: LangEnum.EN,
    label: window['$t']('ui.langEn')
  },
  {
    value: LangEnum.ZH_EN,
    label: window['$t']('ui.langZhEn')
  }
]

const viewModeOptions = [
  {
    value: ViewModeEnum.PLANE,
    label: '2D'
  },
  {
    value: ViewModeEnum.STEREOSCOPIC,
    label: '3D'
  }
]

const featuresOptions = [
  {
    value: FeaturesEnum.BG,
    label: window['$t']('ui.showMapBackground')
  },
  {
    value: FeaturesEnum.POINT,
    label: window['$t']('ui.showMapPoints')
  },
  {
    value: FeaturesEnum.ROAD,
    label: window['$t']('ui.showRoads')
  },
  {
    value: FeaturesEnum.BUILDING,
    label: window['$t']('ui.showBuildings')
  }
]

const MarkerOptions = [
  {
    value: MarkerEnum.CIRCLE_MARKER,
    label: window['$t']('ui.markerCircle')
  },
  {
    value: MarkerEnum.MARKER,
    label: window['$t']('ui.markerPin')
  },
  {
    value: MarkerEnum.NONE,
    label: window['$t']('ui.markerHidden')
  }
]
</script>
