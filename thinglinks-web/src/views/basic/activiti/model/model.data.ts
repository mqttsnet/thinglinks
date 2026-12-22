import { BasicColumn, FormSchema } from '/@/components/Table';
import { useI18n } from '/@/hooks/web/useI18n';
import { FormSchemaExt, RuleType } from '/@/api/thinglinks/common/formValidateService';

const { t } = useI18n();
// 列表页字段
export const columns: BasicColumn[] = [
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '模型名称',
    dataIndex: 'name',
    // width: 180,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '模型标识',
    dataIndex: 'key',
    // width: 180,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '描述',
    dataIndex: 'description',
    // width: 150,
    format: (_, record: Recordable) => {
      return record.metaInfo ? JSON.parse(record.metaInfo).description : '';
    },
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '版本',
    dataIndex: 'version',
    width: 100,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '状态',
    dataIndex: 'status',
    width: 80,
    format: (_, record: Recordable) => {
      // i18n-ignore: 未使用的 activiti 页面
      return record?.deploymentId ? '已发布' : '未发布';
    },
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    title: '最后修改时间',
    dataIndex: 'lastUpdateTime',
    sorter: true,
    width: 180,
  },
  {
    title: t('thinglinks.common.createdTime'),
    dataIndex: 'createTime',
    sorter: true,
    width: 180,
  },
];

export const searchFormSchema: FormSchema[] = [
  {
    field: 'name',
    // i18n-ignore: 未使用的 activiti 页面
    label: '模型名称',
    component: 'Input',
    colProps: { span: 6 },
  },
];

// 编辑页字段
export const editFormSchema: FormSchema[] = [
  {
    field: 'id',
    label: 'ID',
    component: 'Input',
    show: false,
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    label: '模型名称',
    field: 'name',
    component: 'Input',
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    label: '模型KEY',
    field: 'key',
    component: 'Input',
  },
  {
    // i18n-ignore: 未使用的 activiti 页面
    label: '描述',
    field: 'description',
    component: 'Input',
  },
];

// 前端自定义表单验证规则
export const customFormSchemaRules = (_): Partial<FormSchemaExt>[] => {
  return [
    {
      field: 'name',
      type: RuleType.append,
      rules: [{ trigger: 'blur', required: true }],
    },
    {
      field: 'key',
      type: RuleType.append,
      rules: [{ trigger: 'blur', required: true }],
    },
  ];
};
