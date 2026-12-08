import { describe, expect, it, jest } from '@jest/globals';
import { mount } from '@vue/test-utils';
import { nextTick, reactive, ref } from 'vue';
import DictLabel from '/@/components/Dict/src/DictLabel.vue';
import { useDict } from '/@/components/Dict/src/useDict';

interface Entry {
  key: string;
  name: string;
  value?: string | number | boolean;
  i18nJson?: string;
  dataType?: string;
  cssClass?: string;
  cssStyle?: string;
  icon?: string;
}

const mockLists = reactive<Record<string, Entry[]>>({});
const mockLocale = ref('en');
const mockStore = {
  getDictItemList: (type: string) => mockLists[type] || [],
  isLoaded: (type: string) => !!mockLists[type]?.length,
  loadingPromise: null as Promise<void> | null,
};
jest.mock('/@/store/modules/dict', () => ({ useDictStore: () => mockStore }));
jest.mock('/@/locales/setupI18n', () => ({
  i18n: { global: { get locale() { return mockLocale; } } },
}));
jest.mock('/@/hooks/web/useI18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }));
jest.mock('/@/components/Icon', () => ({ Icon: { name: 'Icon', template: '<i />' } }));

describe('dictionary presentation', () => {
  it('reads cached lists through both aliases and waits only for pending data', async () => {
    const dict = useDict();
    mockLists.cached = [{ key: '0', name: 'zero' }];
    const cached = mockLists.cached;
    let release!: () => void;
    mockStore.loadingPromise = new Promise<void>((resolve) => { release = resolve; });
    const loading = dict.getDictListAsync('loading');
    expect(await dict.getDictListAsync('cached')).toBe(cached);
    expect(await dict.initGetDictList('cached')).toBe(cached);
    expect(await dict.getDicListUpgrade('cached')).toBe(cached);
    mockLists.loading = [{ key: 'fresh', name: 'fresh' }];
    release();
    expect(await loading).toBe(mockLists.loading);
    mockStore.loadingPromise = null;
    expect(await dict.getDictListAsync('unknown')).toEqual([]);
  });

  it('matches original keys exactly, including 0 and false, and retains dictionary order', () => {
    const { getDictLabel } = useDict();
    mockLists.numeric = [
      { key: '01', name: 'padded', dataType: '2' },
      { key: '1', name: 'one', dataType: '2' },
      { key: '0', name: 'zero', dataType: '2' },
    ];
    mockLists.boolean = [
      { key: '0', name: 'numeric zero', value: false, dataType: '3' },
      { key: 'false', name: 'literal false', value: false, dataType: '3' },
    ];
    expect(getDictLabel('numeric', 1)).toBe('one');
    expect(getDictLabel('numeric', 0)).toBe('zero');
    expect(getDictLabel('numeric', '01')).toBe('padded');
    expect(getDictLabel('numeric', [0, '01', 0])).toBe('padded,zero');
    expect(getDictLabel('numeric', '0,1')).toBe('one,zero');
    expect(getDictLabel('boolean', false)).toBe('literal false');
    expect(getDictLabel('boolean', 0)).toBe('numeric zero');
    for (const value of ['', [], null, undefined, 'unregistered']) {
      expect(getDictLabel('numeric', value, 'missing')).toBe('missing');
    }
  });

  it('uses the active translation, including missing-language and malformed-data behavior', () => {
    const { getDictLabel } = useDict();
    mockLists.translated = [
      { key: 'good', name: 'base', i18nJson: '{"en":"English","ja":"日本語"}' },
      { key: 'other', name: 'another', i18nJson: '{"zh":"中文"}' },
      { key: 'invalid', name: 'literal', i18nJson: 'invalid' },
    ];
    expect(getDictLabel('translated', 'good')).toBe('English');
    mockLocale.value = 'ja';
    expect(getDictLabel('translated', 'invalid,good')).toBe('日本語,literal');
    expect(getDictLabel('translated', 'other', 'missing')).toBe('');
    mockLocale.value = 'en';
  });

  it('renders original names and resolves explicit display values independently from keys', async () => {
    mockLists.display = [
      { key: 'a', name: 'first', value: false, i18nJson: '{"en":"translated"}' },
      { key: 'b', name: 'second', value: 0 },
      { key: '01', name: 'padded' },
      { key: '1', name: 'one' },
    ];
    const label = mount(DictLabel, {
      props: { dictType: 'display', dictValue: [0, false], defaultValue: 'missing' },
    });
    expect(label.findAll('.dict-label').map((item) => item.text())).toEqual(['first', 'second']);
    await label.setProps({ dictValue: 'a' });
    expect(label.text()).toBe('missing');
    await label.setProps({ dictValue: false });
    expect(label.text()).toBe('first');
    await label.setProps({ dictValue: 0 });
    expect(label.text()).toBe('second');
    await label.setProps({ dictValue: 1 });
    expect(label.text()).toBe('one');
    for (const value of ['', [], undefined]) {
      await label.setProps({ dictValue: value });
      expect(label.text()).toBe('missing');
    }
  });

  it('refreshes fallback, tag, badge and plain text when data or props change', async () => {
    const label = mount(DictLabel, {
      props: { dictType: 'status', dictValue: ['ok', 'no', 'idle', 'plain'], defaultValue: 'missing' },
    });
    expect(label.text()).toBe('missing');
    mockLists.status = [
      { key: 'ok', name: 'yes', cssClass: 'tag green', icon: 'ok' },
      { key: 'no', name: 'no', cssClass: 'badge warning error-muted' },
      { key: 'idle', name: 'idle', cssClass: 'quiet', cssStyle: 'color: blue' },
      { key: 'plain', name: 'custom class', cssClass: 'tag' },
    ];
    await nextTick();
    expect(label.get('.ant-tag-green').text()).toBe('yes');
    expect(label.find('.ant-badge-status-error').exists()).toBe(true);
    expect(label.get('.quiet').attributes('style')).toContain('blue');
    expect(label.get('.tag').text()).toBe('custom class');
    expect(label.find('i').exists()).toBe(true);
    await label.setProps({ icon: false, dictValue: 'ok' });
    expect(label.text()).toBe('yes');
    expect(label.find('i').exists()).toBe(false);
    await label.setProps({ dictType: 'unknown' });
    expect(label.text()).toBe('missing');
  });
});
