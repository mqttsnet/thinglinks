/**
 * 有些中文会随大屏项目数据保存（组件标题、默认分组名、交互事件名称等），数据本身保持不变，
 * 只在显示时按这里的对照翻译；查不到就显示原文（例如用户自己起的名称）。
 */
import project from './zh/project'
import ui from './zh/ui'

const keyByText = new Map<string, string>()

// 组件默认标题
Object.entries(project)
  .filter(([key]) => key.startsWith('component_'))
  .forEach(([key, text]) => keyByText.set(text as string, `project.${key}`))

// i18n-ignore 保存在项目数据里的原文
keyByText.set('NaiveUI-进度', 'ui.progressTitle')

const uiKeys: (keyof typeof ui)[] = [
  'group',
  'selectDone',
  'selectedItem',
  'date',
  'startTime',
  'endTime',
  'dateRange',
  'routeLogin',
  'routeWorkspace',
  'routePreview',
  'routeProject',
  'routeMyProject',
  'routeTemplate',
  'routeMarket',
  'edit'
]
uiKeys.forEach(key => keyByText.set(ui[key], `ui.${key}`))

export const translateDataText = (text: string, t?: (key: string) => string): string => {
  const key = keyByText.get(text)
  return key && t ? t(key) : text
}
