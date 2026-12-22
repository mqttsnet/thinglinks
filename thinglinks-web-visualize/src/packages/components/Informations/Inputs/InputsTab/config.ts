import cloneDeep from 'lodash/cloneDeep'
import { PublicConfigClass } from '@/packages/public'
import { CreateComponentType } from '@/packages/index.d'
import { chartInitConfig } from '@/settings/designSetting'
import { COMPONENT_INTERACT_EVENT_KET } from '@/enums/eventEnum'
import { interactActions, ComponentInteractEventEnum } from './interact'
import { InputsTabConfig } from './index'

export const option = {
  // 时间组件展示类型，必须和 interactActions 中定义的数据一致
  [COMPONENT_INTERACT_EVENT_KET]: ComponentInteractEventEnum.DATA,
  // 默认值
  tabLabel: '选项1', // i18n-ignore 组件示例数据或样式取值，随项目数据保存
  // 样式
  tabType: 'segment',
  // 暴露配置内容给用户
  dataset: [
    {
      label: '选项1', // i18n-ignore 组件示例数据或样式取值，随项目数据保存
      value: '1'
    },
    {
      label: '选项2', // i18n-ignore 组件示例数据或样式取值，随项目数据保存
      value: '2'
    },
    {
      label: '选项3', // i18n-ignore 组件示例数据或样式取值，随项目数据保存
      value: '3'
    }
  ]
}

export default class Config extends PublicConfigClass implements CreateComponentType {
  public key = InputsTabConfig.key
  public attr = { ...chartInitConfig, w: 460, h: 32, zIndex: -1 }
  public chartConfig = cloneDeep(InputsTabConfig)
  public interactActions = interactActions
  public option = cloneDeep(option)
}
