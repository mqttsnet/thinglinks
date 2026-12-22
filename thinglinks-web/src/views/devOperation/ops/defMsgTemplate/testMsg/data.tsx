import { FormSchema } from '/@/components/Table';
import { FormSchemaExt } from '/@/api/thinglinks/common/formValidateService';
import { useI18n } from '/@/hooks/web/useI18n';
const { t } = useI18n();
// 编辑页字段
export const editFormSchema = (): FormSchema[] => {
  return [
    {
      field: 'code',
      label: t('devOperation.ops.defMsgTemplate.code'),
      component: 'Input',
      show: false,
    },
    {
      field: 'content',
      label: 'content',
      component: 'Input',
      show: false,
    },
    {
      label: t('devOperation.ops.defMsgTemplate.title'),
      field: 'title',
      component: 'Input',
      dynamicReadonly: true,
      colProps: { span: 12 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.testName'),
      field: 'name',
      component: 'Input',
      dynamicReadonly: true,
      colProps: { span: 12 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.bizId'),
      field: 'bizId',
      component: 'Input',
      colProps: { span: 12 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.bizType'),
      field: 'bizType',
      component: 'Input',
      colProps: { span: 12 },
    },
    {
      label: t('devOperation.ops.defMsgTemplate.author'),
      field: 'author',
      component: 'Input',
    },
    {
      label: t('devOperation.ops.defMsgTemplate.paramList'),
      field: 'paramList',
      component: 'Input',
      slot: 'paramList',
      required: true,
      defaultValue: [],
    },
    {
      label: t('thinglinks.common.receiveBy'),
      field: 'recipientList',
      component: 'Input',
      slot: 'recipientList',
      defaultValue: [],
    },
  ];
};

// 前端自定义表单验证规则
export const customFormSchemaRules = (): Partial<FormSchemaExt>[] => {
  return [];
};
