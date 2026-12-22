import { PublicConfigClass } from '@/packages/public'
import { CreateComponentType } from '@/packages/index.d'
import { ProcessConfig } from './index'
import { chartInitConfig } from '@/settings/designSetting'
import cloneDeep from 'lodash/cloneDeep'


export const types = [
  {
    get label() { return window['$t']('ui.progressLine') },
    value: 'line'
  },
  {
    get label() { return window['$t']('ui.circle') },
    value: 'circle'
  },
  {
    get label() { return window['$t']('ui.dashboardGauge') },
    value: 'dashboard'
  },
]

export const indicatorPlacements = [
  {
    get label() { return window['$t']('ui.inside') },
    value: 'inside'
  },
  {
    get label() { return window['$t']('ui.outside') },
    value: 'outside'
  }
]

export const option = {
  dataset: 36,
  // 默认类型
  type: types[2].value,
  // 进行时效果
  processing: true,
  // 主颜色
  color: '#4992FFFF',
  // 轨道颜色
  railColor: '#3e3e3f', 
  // 指标
  unit: '%',
  // 指标大小
  indicatorTextSize: 34,
  // 指标位置（线条时可用）
  indicatorPlacement: 'outside',
  // 指标颜色
  indicatorTextColor: '#FFFFFFFF',
  // 偏移角度
  offsetDegree: 0
}

export default class Config extends PublicConfigClass implements CreateComponentType {
  public key = ProcessConfig.key
  public attr = { ...chartInitConfig, h: 500, zIndex: -1 }
  public chartConfig = cloneDeep(ProcessConfig)
  public option = cloneDeep(option)
}