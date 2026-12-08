import { FormSchema } from '/@/components/Form';
import { useI18n } from '/@/hooks/web/useI18n';
import { ActionEnum } from '/@/enums/commonEnum';
import { Ref, ref, unref } from 'vue';
import { scopes } from '/@/api/basic/system/defMcpCredential';

const { t } = useI18n();

/** 作用域两种模式：全部（含将来新增）与逐项勾选 */
export const SCOPE_ALL = '*';
export const SCOPE_CUSTOM = 'custom';

/**
 * 可勾选的作用域，进页面时向服务端取一次。
 *
 * <p>不在前端硬编码这张表：后端加了新能力域而前端没跟上的话，
 * 用户永远勾不到它，而两边代码看起来都没问题。
 */
export const scopeOptions = ref<{ label: string; value: string }[]>([]);

/**
 * 能力名取前端 i18n，取不到才用服务端下发的那个。
 *
 * <p>清单由服务端定（前端硬编码会漏掉新增的能力域），展示名由前端译（服务端只有中文）。
 * 后端新增一个码而前端还没翻译时，回落显示服务端的名字——比显示空白或原始码好，
 * 至少用户看得懂那是什么，也看得出前端还没跟上。
 */
function scopeLabel(code: string, fallback: string) {
  const key = `thinglinks.profile.mcpCredential.scopeLabel.${code.replace(/:(\w)/g, (_, c) =>
    c.toUpperCase(),
  )}`;
  const translated = t(key);
  return translated === key ? fallback : translated;
}

export async function loadScopeOptions() {
  if (scopeOptions.value.length) {
    return;
  }
  const list = await scopes();
  scopeOptions.value = (list ?? []).map((item) => ({
    label: scopeLabel(item.code, item.label),
    value: item.code,
  }));
}

/**
 * 新建时可填名称、有效期与备注；改名时只保留名称，
 * 有效期与凭证本身签发后不可变，改动等同于重新签发
 */
export const editFormSchema = (type: Ref<ActionEnum>): FormSchema[] => [
  {
    field: 'id',
    label: 'ID',
    component: 'Input',
    show: false,
  },
  {
    field: 'name',
    label: t('thinglinks.profile.mcpCredential.name'),
    component: 'Input',
    componentProps: {
      maxlength: 64,
      placeholder: t('thinglinks.profile.mcpCredential.namePlaceholder'),
    },
  },
  {
    field: 'expireTime',
    label: t('thinglinks.profile.mcpCredential.expireTime'),
    component: 'DatePicker',
    componentProps: {
      showTime: true,
      valueFormat: 'YYYY-MM-DD HH:mm:ss',
      style: { width: '100%' },
      placeholder: t('thinglinks.profile.mcpCredential.expireTimePlaceholder'),
      // FormItem 默认把弹层挂到触发元素父节点上，带时间的面板会被弹窗内容区裁掉，改挂 body
      getPopupContainer: () => document.body,
    },
    ifShow: () => unref(type) === ActionEnum.ADD,
  },
  {
    field: 'scopeMode',
    label: t('thinglinks.profile.mcpCredential.scope'),
    component: 'RadioGroup',
    defaultValue: SCOPE_ALL,
    componentProps: {
      options: [
        { label: t('thinglinks.profile.mcpCredential.scopeAll'), value: SCOPE_ALL },
        { label: t('thinglinks.profile.mcpCredential.scopeCustom'), value: SCOPE_CUSTOM },
      ],
    },
    helpMessage: [t('thinglinks.profile.mcpCredential.scopeHelp')],
  },
  {
    field: 'scopeCodes',
    label: ' ',
    component: 'CheckboxGroup',
    // 「全部」是独立选项而不是「把所有框都勾上」：将来加了新的能力域，
    // 选「全部」的凭证自动包含，逐个勾选的不会。画成全勾的话，
    // 用户看到九个勾、行为却少一个，没有任何地方会提示他
    ifShow: ({ values }) => values.scopeMode === SCOPE_CUSTOM,
    componentProps: {
      options: scopeOptions,
    },
    rules: [
      {
        required: true,
        message: t('thinglinks.profile.mcpCredential.scopeRequired'),
        type: 'array',
      },
    ],
  },
  {
    field: 'remark',
    label: t('thinglinks.profile.mcpCredential.remark'),
    component: 'InputTextArea',
    componentProps: {
      maxlength: 255,
      rows: 3,
    },
    ifShow: () => unref(type) === ActionEnum.ADD,
  },
];
