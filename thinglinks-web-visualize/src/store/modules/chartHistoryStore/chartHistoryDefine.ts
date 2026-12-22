import { HistoryTargetTypeEnum, HistoryActionTypeEnum } from './chartHistoryStore.d'

export const historyActionTypeName = {
  [HistoryActionTypeEnum.ADD]: '新增', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.DELETE]: '删除', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.UPDATE]: '更新', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.MOVE]: '移动', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.PASTE]: '粘贴', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.COPY]: '复制', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.CUT]: '剪切', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.TOP]: '置顶', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.BOTTOM]: '置底', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.UP]: '上移', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.DOWN]: '下移', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.GROUP]: '成组', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.UN_GROUP]: '解组', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.LOCK]: '锁定', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.UNLOCK]: '解锁', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.HIDE]: '隐藏', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
  [HistoryActionTypeEnum.SHOW]: '显示', // i18n-ignore 兜底值，界面用 EditHistory 里的翻译

  [HistoryTargetTypeEnum.CANVAS]: '画布初始化' // i18n-ignore 兜底值，界面用 EditHistory 里的翻译
}
