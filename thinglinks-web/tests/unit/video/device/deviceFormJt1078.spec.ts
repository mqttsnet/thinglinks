import { ref } from 'vue';
import { ActionEnum } from '/@/enums/commonEnum';
import { editFormSchema } from '/@/views/video/device/info/info.data';
import zhCN from '/@/locales/lang/zh-CN/video/device/info';
import enUS from '/@/locales/lang/en-US/video/device/info';
import ja from '/@/locales/lang/ja/video/device/info';

type Values = Record<string, unknown>;
type Schema = {
  field: string;
  required?: boolean;
  componentProps?: Values | ((arg: { formModel: Values }) => Values);
  helpMessage?: string | ((arg: { values: Values }) => string);
  ifShow?: (arg: { values: Values }) => boolean;
};

const find = (field: string) => {
  const schema = (editFormSchema(ref(ActionEnum.EDIT)) as unknown as Schema[]).find(
    (item) => item.field === field,
  );
  if (!schema) throw new Error(`schema ${field} not found`);
  return schema;
};

describe('JT1078 建档表单', () => {
  it('通道数只在 JT1078 下出现，必填且限定 1~255', () => {
    const schema = find('channelCount');

    expect(schema.ifShow?.({ values: { accessProtocol: 'JT1078' } })).toBe(true);
    expect(schema.ifShow?.({ values: { accessProtocol: 'jt1078' } })).toBe(true);
    expect(schema.ifShow?.({ values: { accessProtocol: 'GB28181' } })).toBe(false);
    expect(schema.ifShow?.({ values: { accessProtocol: 'RTSP' } })).toBe(false);
    expect(schema.required).toBe(true);
    expect(schema.componentProps).toMatchObject({ min: 1, max: 255 });
  });

  it('设备标识的提示按协议切换，JT1078 填终端手机号', () => {
    const schema = find('deviceIdentification');
    const help = schema.helpMessage as (arg: { values: Values }) => string;
    const props = schema.componentProps as (arg: { formModel: Values }) => Values;

    expect(help({ values: { accessProtocol: 'JT1078' } })).not.toEqual(
      help({ values: { accessProtocol: 'GB28181' } }),
    );
    expect(props({ formModel: { accessProtocol: 'JT1078' } }).placeholder).not.toEqual(
      props({ formModel: { accessProtocol: 'GB28181' } }).placeholder,
    );
  });

  it('认证凭据带上按协议说明的帮助文案', () => {
    expect(find('authSecret').helpMessage).toBeDefined();
  });

  it('三种语言都补齐了新文案', () => {
    const keys = [
      'deviceIdentificationJt1078Help',
      'deviceIdentificationJt1078Placeholder',
      'channelCountHelp',
      'authSecretHelp',
    ];
    for (const pack of [zhCN, enUS, ja] as Values[]) {
      for (const key of keys) {
        expect(typeof pack[key]).toBe('string');
      }
    }
  });
});
