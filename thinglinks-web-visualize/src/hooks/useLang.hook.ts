import { computed } from 'vue'
import { LangEnum } from '@/enums/styleEnum'
import { useLangStore } from '@/store/modules/langStore/langStore'
import { zhCN, enUS, dateEnUS, dateZhCN } from 'naive-ui'

type LangStoreType = typeof useLangStore

// 组件库自带的英文占位文字是 Please Input / Please Select，换成和界面其他地方一致的写法
const enLocale = {
  ...enUS,
  Input: { ...enUS.Input, placeholder: 'Enter' },
  Select: { ...enUS.Select, placeholder: 'Select' }
}

// 语言切换
export const useLang = () => {
  const lang = useLangStore()
  
  const locale = computed(() => {
    return lang.getLang === LangEnum.ZH ? zhCN : enLocale
  })

  const dateLocale = computed(() => {
    return lang.getLang === LangEnum.ZH ? dateZhCN : dateEnUS
  })

  return {
    locale,
    dateLocale
  }
}
