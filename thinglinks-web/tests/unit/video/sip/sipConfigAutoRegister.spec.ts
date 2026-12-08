import { ref } from 'vue';
import { ActionEnum } from '/@/enums/commonEnum';
import { editFormSchema } from '/@/views/video/sip/config/sipConfig.data';
import zhCN from '/@/locales/lang/zh-CN/video/sip/config';
import enUS from '/@/locales/lang/en-US/video/sip/config';
import ja from '/@/locales/lang/ja/video/sip/config';

type Values = Record<string, unknown>;
type Schema = { field: string; defaultValue?: unknown; componentProps?: Values };

const find = (field: string) => {
  const schema = (editFormSchema(ref(ActionEnum.EDIT)) as unknown as Schema[]).find(
    (item) => item.field === field,
  );
  if (!schema) throw new Error(`schema ${field} not found`);
  return schema;
};

describe('SIP 接入配置的自动建档字段', () => {
  it('允许自动建档默认开启，与后端缺省一致', () => {
    const schema = find('allowDeviceAutoRegister');

    expect(schema.defaultValue).toBe(1);
    const options = schema.componentProps?.options as { value: number }[];
    expect(options.map((option) => option.value)).toEqual([1, 0]);
  });

  it('通道数上限默认 64，至少为 1', () => {
    const schema = find('autoRegisterChannelLimit');

    expect(schema.defaultValue).toBe(64);
    expect(schema.componentProps).toMatchObject({ min: 1 });
  });

  it('三种语言都补齐了标签与帮助文案', () => {
    const keys = [
      'allowDeviceAutoRegister',
      'autoRegisterChannelLimit',
      'allowDeviceAutoRegisterHelp',
      'autoRegisterChannelLimitHelp',
    ];
    for (const pack of [zhCN, enUS, ja] as Values[]) {
      for (const key of keys) {
        expect(typeof pack[key]).toBe('string');
      }
    }
  });
});
