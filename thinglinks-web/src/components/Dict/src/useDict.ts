import { unref } from 'vue';
import { useI18n } from '/@/hooks/web/useI18n';
import { i18n } from '/@/locales/setupI18n';
import { useDictStore } from '/@/store/modules/dict';

type DictionaryValue = string | number | boolean | unknown[] | null;

export function useDict() {
  const store = useDictStore();
  const { t } = useI18n();

  function getDictList(type: string): Recordable[] {
    return store.getDictItemList(type);
  }

  function selectedItems(type: string, value: DictionaryValue | undefined, field: 'key' | 'value') {
    if (value == null || String(value) === '') return [];
    const selection = `,${value},`;
    return getDictList(type).filter((item) => {
      if (!item) return false;
      // Raw API records carry a key. Option records can specify a separate display value.
      const identifier = field === 'key' ? item.key : item.value ?? item.key;
      return identifier != null && selection.includes(`,${identifier},`);
    });
  }

  function selectedOptions(type: string, value?: DictionaryValue) {
    return selectedItems(type, value, 'value');
  }

  function getDictLabel(type: string, value?: DictionaryValue, fallback = t('未知')) {
    const items = selectedItems(type, value, 'key');
    if (!items.length) return fallback;
    return items.map((item) => {
      if (item.i18nJson) {
        try {
          return JSON.parse(item.i18nJson)[unref(i18n.global.locale)];
        } catch {
          return item.name;
        }
      }
      return item.name;
    }).join(',');
  }

  function currentList(type: string) {
    return Promise.resolve(getDictList(type));
  }

  async function getDictListAsync(type: string) {
    if (!store.isLoaded(type)) await store.loadingPromise;
    return getDictList(type);
  }

  return {
    selectedOptions,
    getDictList,
    getDictLabel,
    getDictListAsync,
    getDicListUpgrade: currentList,
    initGetDictList: currentList,
  };
}
