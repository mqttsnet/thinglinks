import { ref } from 'vue';
import { ActionEnum } from '/@/enums/commonEnum';
import { MediaServerType } from '/@/enums/video/mediaServer';
import { editFormSchema } from '/@/views/video/media/server/server.data';
import zhCN from '/@/locales/lang/zh-CN/video/media/server';
import enUS from '/@/locales/lang/en-US/video/media/server';
import ja from '/@/locales/lang/ja/video/media/server';

type Rule = { validator?: (rule: unknown, value: unknown) => Promise<void> };
type Schema = {
  field: string;
  dynamicRules?: (arg: { values: Record<string, unknown> }) => Rule[];
};

const autoConfigRules = (type: string) => {
  const schema = (editFormSchema(ref(ActionEnum.EDIT)) as unknown as Schema[]).find(
    (item) => item.field === 'autoConfig',
  );
  if (!schema?.dynamicRules) throw new Error('autoConfig dynamicRules not found');
  return schema.dynamicRules({ values: { type } });
};

const rejected = async (rules: Rule[], value: unknown) => {
  for (const rule of rules) {
    try {
      await rule.validator?.({}, value);
    } catch {
      return true;
    }
  }
  return false;
};

describe('流媒体节点的自动配置开关', () => {
  it('ZLM 节点关闭自动配置时校验不通过', async () => {
    const rules = autoConfigRules(MediaServerType.ZLM);

    expect(await rejected(rules, false)).toBe(true);
    expect(await rejected(rules, true)).toBe(false);
  });

  it('ABL 节点不走 Hook 凭据，不受限制', async () => {
    expect(await rejected(autoConfigRules('abl'), false)).toBe(false);
  });

  it('三种语言都补齐了提示文案', () => {
    for (const pack of [zhCN, enUS, ja] as Record<string, unknown>[]) {
      expect(typeof pack.autoConfigRequiredForZlm).toBe('string');
    }
  });
});
