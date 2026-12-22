import { BasicColumn, FormSchema } from '/@/components/Table';
import { useI18n } from '/@/hooks/web/useI18n';
import { FormSchemaExt } from '/@/api/thinglinks/common/formValidateService';

const { t } = useI18n();
// 列表页字段
export const columns: BasicColumn[] = [
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '流程名称',
    dataIndex: 'name',
    // width: 180,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '部署名称',
    dataIndex: 'deploymentName',
    // width: 180,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '流程标识',
    dataIndex: 'key',
    width: 150,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '流程版本',
    dataIndex: 'version',
    width: 100,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '状态',
    dataIndex: 'suspensionStateName',
    width: 80,
  },
  {
    title: t('thinglinks.common.createdTime'),
    dataIndex: 'deploymentTime',
    sorter: true,
    width: 180,
  },
];

export const searchFormSchema: FormSchema[] = [
  {
    field: 'name',
    // i18n-ignore: 未使用的 activiti 页面
    label: '流程名称',
    component: 'Input',
    colProps: { span: 6 },
  },
  {
    field: 'key',
    // i18n-ignore: 未使用的 activiti 页面
    label: '流程标识',
    component: 'Input',
    colProps: { span: 6 },
  },
];

export const uploadFormSchema: FormSchema[] = [
  {
    // i18n-ignore: 未使用的 activiti 页面
    label: '部署名称',
    field: 'name',
    component: 'Input',
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    label: '流程文件',
    field: 'file',
    component: 'Input',
    slot: 'file',
  },
];

// 前端自定义表单验证规则
export const customFormSchemaRules = (_): Partial<FormSchemaExt>[] => {
  return [];
};
