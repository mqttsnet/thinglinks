// 公共类型声明
import { ConfigType, PackagesCategoryEnum } from '@/packages/index.d'
// 当前[信息模块]分类声明
import { ChatCategoryEnum, getChatCategoryEnumName } from '../../index.d'

export const ProcessConfig: ConfigType = {
  // 唯一key
  key: 'Process',
  // 图表组件渲染 Components 格式: V + key
  chartKey: 'VProcess',
  // 配置组件渲染 Components 格式: VC + key
  conKey: 'VCProcess',
  // 名称
  title: 'NaiveUI-进度',  // i18n-ignore 组件标题会存进项目数据，显示时由 getComponentTitle 翻译
  // 子分类目录
  category: ChatCategoryEnum.MORE,
  // 子分类目录
  get categoryName() { return getChatCategoryEnumName().MORE },
  // 包分类
  package: PackagesCategoryEnum.CHARTS,
  // 图片
  image: 'process.png'
}