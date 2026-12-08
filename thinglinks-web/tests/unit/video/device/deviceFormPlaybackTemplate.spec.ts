import { ref } from 'vue';
import { ActionEnum } from '/@/enums/commonEnum';
import { editFormSchema } from '/@/views/video/device/info/info.data';
import zhCN from '/@/locales/lang/zh-CN/video/device/info';
import enUS from '/@/locales/lang/en-US/video/device/info';
import ja from '/@/locales/lang/ja/video/device/info';

type Schema = { field: string; ifShow?: (arg: { values: Record<string, unknown> }) => boolean };

const find = (field: string) =>
  (editFormSchema(ref(ActionEnum.EDIT)) as unknown as Schema[]).find(
    (item) => item.field === field,
  );

const shownFor = (field: string, accessProtocol: string) => {
  const schema = find(field);
  if (!schema) throw new Error(`schema ${field} not found`);
  return schema.ifShow?.({ values: { accessProtocol } }) ?? true;
};

describe('RTSP 设备侧回放模板的表单入口', () => {
  it.each(['streamSourcePlaybackTemplate', 'streamSourcePlaybackTimeFormat'])(
    '%s 只在 RTSP 下出现',
    (field) => {
      expect(find(field)).toBeDefined();
      expect(shownFor(field, 'RTSP')).toBe(true);
      expect(shownFor(field, 'rtsp')).toBe(true);
      // ONVIF 的设备侧回放走 Profile G，模板配了也不会被读，放出来是误导
      expect(shownFor(field, 'ONVIF')).toBe(false);
      expect(shownFor(field, 'GB28181')).toBe(false);
    },
  );

  it('拉流源的既有字段仍然 RTSP / ONVIF 都显示', () => {
    expect(shownFor('streamSourceUrl', 'ONVIF')).toBe(true);
    expect(shownFor('streamSourceUrl', 'RTSP')).toBe(true);
  });
});

describe('回放模板帮助文案里的占位符', () => {
  // vue-i18n 会把普通字符串里的 {startTime} 当插值吃掉，界面上只剩两个空。
  // 这三条必须是函数式消息，且原文里的占位符一个字符都不能少。
  it.each([
    ['zh-CN', zhCN],
    ['en-US', enUS],
    ['ja', ja],
  ])('%s 用函数式消息保住 {startTime} / {endTime}', (_lang, pack) => {
    const help = (pack as Record<string, unknown>).streamSourcePlaybackTemplateHelp;
    expect(typeof help).toBe('function');
    const text = (help as () => string)();
    expect(text).toContain('{startTime}');
    expect(text).toContain('{endTime}');
  });

  it('三种语言都补齐了两个新标签', () => {
    for (const pack of [zhCN, enUS, ja] as Record<string, unknown>[]) {
      expect(typeof pack.streamSourcePlaybackTemplate).toBe('string');
      expect(typeof pack.streamSourcePlaybackTimeFormat).toBe('string');
      expect(typeof pack.streamSourcePlaybackTimeFormatHelp).toBe('string');
    }
  });
});
