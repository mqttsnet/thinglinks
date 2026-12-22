import { Ref } from 'vue';
import { Tag } from 'ant-design-vue';
import { ActionEnum, DictEnum } from '/@/enums/commonEnum';
import {
  dictAllComponentProps,
  dictComponentProps,
  stateComponentProps,
} from '/@/utils/thinglinks/common';
import { BasicColumn, FormSchema } from '/@/components/Table';
import { useI18n } from '/@/hooks/web/useI18n';
import { FormSchemaExt, RuleType } from '/@/api/thinglinks/common/formValidateService';
import { InterfaceExecModeEnum } from '/@/enums/biz/base';
import { check } from '/@/api/devOperation/ops/defInterface';
import { Rule } from '/@/components/Form';

const { t } = useI18n();
// 列表页字段
export const columns = (): BasicColumn[] => {
  return [
    {
      title: t('devOperation.ops.defInterface.code'),
      dataIndex: 'code',
    },
    {
      title: t('devOperation.ops.defInterface.name'),
      dataIndex: 'name',
    },
    {
      title: t('devOperation.ops.defInterface.execMode'),
      dataIndex: ['echoMap', 'execMode'],
      key: 'execMode',
    },
    {
      title: t('devOperation.ops.defInterface.state'),
      dataIndex: 'state',
      width: 100,
      customRender: ({ record }) => {
        const text = record.state ? t('thinglinks.common.enable') : t('thinglinks.common.disable');
        const color = record.state ? 'success' : 'error';
        return <Tag color={color}>{text}</Tag>;
      },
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
      label: t('devOperation.ops.defInterface.code'),
      field: 'code',
      component: 'Input',
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defInterface.name'),
      field: 'name',
      component: 'Input',
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defInterface.execMode'),
      field: 'execMode',
      component: 'ApiRadioGroup',
      componentProps: {
        ...dictAllComponentProps(DictEnum.InterfaceExecModeEnum),
        isBtn: true,
      },
      colProps: { span: 8 },
    },
    {
      label: t('devOperation.ops.defInterface.state'),
      field: 'state',
      component: 'RadioButtonGroup',
      componentProps: {
        ...stateComponentProps(true),
      },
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
      label: t('devOperation.ops.defInterface.code'),
      field: 'code',
      component: 'Input',
    },
    {
      label: t('devOperation.ops.defInterface.name'),
      field: 'name',
      component: 'Input',
    },
    {
      label: t('devOperation.ops.defInterface.execMode'),
      field: 'execMode',
      component: 'ApiRadioGroup',
      componentProps: {
        ...dictComponentProps(DictEnum.InterfaceExecModeEnum),
        isBtn: true,
      },
      defaultValue: InterfaceExecModeEnum.IMPL_CLASS,
    },
    {
      label: t('devOperation.ops.defInterface.implClass'),
      field: 'implClass',
      component: 'Input',
      dynamicRules: ({ values }) => {
        const rules: Rule[] = [];
        if (values.execMode === InterfaceExecModeEnum.IMPL_CLASS) {
          rules.push({
            required: true,
            message: t('common.rules.require'),
            ruleType: RuleType.append,
          });
        }
        return rules;
      },
      ifShow: ({ values }) => {
        return values.execMode === InterfaceExecModeEnum.IMPL_CLASS;
      },
    },
    {
      label: t('devOperation.ops.defInterface.script'),
      field: 'script',
      component: 'Input',
      slot: 'script',
      itemProps: {},
      ifShow: ({ values }) => {
        return values.execMode === InterfaceExecModeEnum.SCRIPT;
      },
      dynamicRules: ({ values }) => {
        const rules: Rule[] = [];
        if (values.execMode === InterfaceExecModeEnum.SCRIPT) {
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
      label: t('devOperation.ops.defInterface.state'),
      field: 'state',
      component: 'RadioGroup',
      componentProps: {
        ...stateComponentProps(),
      },
      defaultValue: true,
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
              return Promise.reject(t('devOperation.ops.defInterface.codeExists'));
            }
            return Promise.resolve();
          },
        },
      ],
    },
  ];
};
