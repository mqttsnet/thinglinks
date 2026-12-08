import { Ref, unref } from 'vue';
import { BasicColumn, FormSchema } from '/@/components/Table';
import { useI18n } from '/@/hooks/web/useI18n';
import { ActionEnum } from '/@/enums/commonEnum';
import { FormSchemaExt } from '/@/api/thinglinks/common/formValidateService';

const { t } = useI18n();
// 列表页字段
export const columns = (): BasicColumn[] => {
  return [
    {
      title: t('devOperation.sop.sopDocInfo.docTitle'),
      dataIndex: 'docTitle',
    },
    {
      title: t('devOperation.sop.sopDocInfo.docName'),
      dataIndex: 'docName',
    },
    {
      title: t('devOperation.sop.sopDocInfo.docVersion'),
      dataIndex: 'docVersion',
      width: 100,
    },
    {
      title: t('devOperation.sop.sopDocInfo.description'),
      dataIndex: 'description',
    },
    {
      title: t('devOperation.sop.sopDocInfo.isPublish'),
      dataIndex: 'isPublish',
      width: 80,
      format: (_, record) => {
        return record.isPublish === 1
          ? t('devOperation.sop.sopDocInfo.publish')
          : t('devOperation.sop.sopDocInfo.offline');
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
      label: t('common.searchText'),
      field: 'docTitle',
      component: 'Input',
      colProps: { span: 6 },
    },
  ];
};

// 编辑页字段
// 只有 token 一个字段：应用名称由后端拿 token 调 Torna 的 module.get 回填，前端不提供编辑入口。
export const editFormSchema = (type: Ref<ActionEnum>): FormSchema[] => {
  return [
    {
      label: t('devOperation.sop.sopDocApp.token'),
      field: 'token',
      component: 'Input',
      required: true,
      componentProps: {
        maxlength: 64,
        allowClear: true,
      },
      // 编辑态换 token 等于把这个应用重新指向另一个 Torna 模块，后果比新增大，提示要说清楚
      helpMessage:
        unref(type) === ActionEnum.ADD
          ? t('devOperation.sop.sopDocInfo.tokenAddHelp')
          : t('devOperation.sop.sopDocInfo.tokenEditHelp'),
    },
  ];
};

// 前端自定义表单验证规则
export const customFormSchemaRules = (_): Partial<FormSchemaExt>[] => {
  return [];
};
