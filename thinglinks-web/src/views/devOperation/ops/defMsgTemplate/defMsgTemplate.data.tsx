import { Ref } from 'vue';
import { Tag } from 'ant-design-vue';
import { ActionEnum, DictEnum } from '/@/enums/commonEnum';
import {
  dictAllComponentProps,
  dictComponentProps,
  stateComponentProps,
  yesNoComponentProps,
} from '/@/utils/thinglinks/common';
import { BasicColumn, FormSchema } from '/@/components/Table';
import { useI18n } from '/@/hooks/web/useI18n';
import { FormSchemaExt, RuleType } from '/@/api/thinglinks/common/formValidateService';
import { MsgTemplateTypeEnum } from '/@/enums/biz/base';
import { check } from '/@/api/devOperation/ops/defMsgTemplate';
import { query } from '/@/api/devOperation/ops/defInterface';
import { Rule } from '/@/components/Form';

const { t } = useI18n();
// 列表页字段
export const columns = (): BasicColumn[] => {
  return [
    {
      title: t('devOperation.ops.defMsgTemplate.type'),
      dataIndex: ['echoMap', 'type'],
      key: 'type',
      width: 100,
    },
    {
      title: t('devOperation.ops.defMsgTemplate.state'),
      dataIndex: 'state',
      width: 80,
      customRender: ({ record }) => {
        const text = record.state ? t('thinglinks.common.enable') : t('thinglinks.common.disable');
        const color = record.state ? 'success' : 'error';
        return <Tag color={color}>{text}</Tag>;
      },
    },
    {
      title: t('devOperation.ops.defMsgTemplate.code'),
      dataIndex: 'code',
    },
    {
      title: t('devOperation.ops.defMsgTemplate.name'),
      dataIndex: 'name',
    },
    {
      title: t('devOperation.ops.defMsgTemplate.title'),
      dataIndex: 'title',
    },
    {
      title: t('thinglinks.common.createdTime'),
      dataIndex: 'createdTime',
      sorter: true,
      width: 180,
    },
  ];
};

export const searchFormSchema = (): FormSchema[] => {
  return [
    {
      label: t('devOperation.ops.defMsgTemplate.type'),
      field: 'type',
      component: 'ApiSelect',
      componentProps: {
        ...dictAllComponentProps(DictEnum.MsgTemplateTypeEnum),
      },
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.code'),
      field: 'code',
      component: 'Input',
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.name'),
      field: 'name',
      component: 'Input',
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.state'),
      field: 'state',
      component: 'RadioButtonGroup',
      componentProps: {
        ...stateComponentProps(true),
      },
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.title'),
      field: 'title',
      component: 'Input',
      colProps: { span: 8 },
    },
    {
      field: 'createTimeRange',
      label: t('thinglinks.common.createdTime'),
      component: 'RangePicker',
      colProps: { span: 8 },
    },
  ];
};

// 编辑页字段
export const editFormSchema = (_type: Ref<ActionEnum>): FormSchema[] => {
  return [
    {
      field: 'id',
      label: 'ID',
      component: 'Input',
      show: false,
    },
    {
      label: t('devOperation.ops.defMsgTemplate.type'),
      field: 'type',
      component: 'ApiSelect',
      componentProps: {
        ...dictComponentProps(DictEnum.MsgTemplateTypeEnum),
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.interfaceId'),
      field: 'interfaceId',
      component: 'ApiSelect',
      componentProps: {
        api: query,
        labelField: 'name',
        valueField: 'id',
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.state'),
      field: 'state',
      component: 'RadioButtonGroup',
      componentProps: {
        ...stateComponentProps(),
      },
      defaultValue: true,
    },
    {
      label: t('devOperation.ops.defMsgTemplate.code'),
      field: 'code',
      component: 'Input',
    },
    {
      label: t('devOperation.ops.defMsgTemplate.name'),
      field: 'name',
      component: 'Input',
    },
    {
      label: t('devOperation.ops.defMsgTemplate.title'),
      field: 'title',
      component: 'Input',
    },
    {
      label: t('devOperation.ops.defMsgTemplate.content'),
      field: 'content',
      component: 'Input',
      slot: 'content',
    },
    {
      label: t('devOperation.ops.defMsgTemplate.script'),
      field: 'script',
      component: 'Input',
      slot: 'script',
    },
    // {
    //   label: t('devOperation.ops.defMsgTemplate.param'),
    //   field: 'param',
    //   component: 'Input',
    // },
    {
      label: t('devOperation.ops.defMsgTemplate.remarks'),
      field: 'remarks',
      component: 'InputTextArea',
    },
    {
      label: t('devOperation.ops.defMsgTemplate.sign'),
      field: 'sign',
      component: 'Input',
      ifShow: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.SMS;
      },
      dynamicRules: ({ values }) => {
        const rules: Rule[] = [];
        if (values.type === MsgTemplateTypeEnum.SMS) {
          rules.push({
            required: true,
            message: t('common.rules.require'),
            ruleType: RuleType.append,
          });
        }
        return rules;
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.templateCode'),
      field: 'templateCode',
      component: 'Input',
      ifShow: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.SMS;
      },
      dynamicRules: ({ values }) => {
        const rules: Rule[] = [];
        if (values.type === MsgTemplateTypeEnum.SMS) {
          rules.push({
            required: true,
            message: t('common.rules.require'),
            ruleType: RuleType.append,
          });
        }
        return rules;
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.target'),
      field: 'target',
      component: 'ApiRadioGroup',
      componentProps: {
        ...dictComponentProps(DictEnum.EchoDictType_Base_NOTICE_TARGET),
      },
      ifShow: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
      required: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.autoRead'),
      field: 'autoRead',
      component: 'RadioGroup',
      defaultValue: true,
      componentProps: {
        ...yesNoComponentProps(),
      },
      ifShow: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
      required: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.remindMode'),
      field: 'remindMode',
      component: 'ApiRadioGroup',
      componentProps: {
        ...dictComponentProps(DictEnum.NoticeRemindModeEnum),
      },
      ifShow: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
      required: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.url'),
      field: 'url',
      component: 'Input',
      ifShow: ({ values }) => {
        return values.type === MsgTemplateTypeEnum.NOTICE;
      },
    },
  ];
};

// 前端自定义表单验证规则
export const customFormSchemaRules = (
  _type: Ref<ActionEnum>,
  getFieldsValue: () => Recordable,
): Partial<FormSchemaExt>[] => {
  return [
    {
      field: 'code',
      type: RuleType.append,
      rules: [
        {
          trigger: ['change', 'blur'],
          async validator(_, value) {
            const model = await getFieldsValue();
            if (value && (await check(value, model?.id))) {
              return Promise.reject(t('devOperation.ops.defMsgTemplate.codeExists'));
            }
            return Promise.resolve();
          },
        },
      ],
    },
  ];
};
