import { FormSchema } from '/@/components/Table';
import { enumComponentProps } from '/@/utils/thinglinks/common';
import { DictEnum } from '/@/enums/commonEnum';
import { useI18n } from '/@/hooks/web/useI18n';

const { t } = useI18n();
// 代码生成页面 表单
export const generatorCodeFormSchema = (): FormSchema[] => {
  return [
    {
      field: 'divider-selects1',
      component: 'Divider',
      label: t('devOperation.developer.defGenTable.backed'),
      helpMessage: [t('devOperation.developer.defGenTable.edit.helpMessage.divider')],
      colProps: {
        span: 24,
      },
    },
    {
      field: 'allBack',
      component: 'ApiRadioGroup',
      label: t('devOperation.developer.defGenTable.edit.batchSettings'),
      componentProps: ({ formActionType }) => {
        return {
          ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
          isBtn: true,
          onChange: (value) => {
            const { setFieldsValue } = formActionType;
            setFieldsValue({
              enum: value,
              saveVo: value,
              updateVo: value,
              resultVo: value,
              pageQuery: value,
              sql: value,
              entity: value,
              xml: value,
              mapper: value,
              manager: value,
              service: value,
              controller: value,
              echoList: value,
            });
          },
        };
      },
      colProps: {
        span: 24,
      },
    },
    {
      field: 'entity',
      component: 'ApiRadioGroup',
      label: 'entity',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'saveVo',
      component: 'ApiRadioGroup',
      label: 'saveVo',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'updateVo',
      component: 'ApiRadioGroup',
      label: 'updateVo',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'resultVo',
      component: 'ApiRadioGroup',
      label: 'resultVo',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'pageQuery',
      component: 'ApiRadioGroup',
      label: 'pageQuery',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'enum',
      component: 'ApiRadioGroup',
      label: 'Enum',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'sql',
      component: 'ApiRadioGroup',
      label: 'sql',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'xml',
      component: 'ApiRadioGroup',
      label: 'xml',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'mapper',
      component: 'ApiRadioGroup',
      label: 'mapper',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'manager',
      component: 'ApiRadioGroup',
      label: 'manager',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'service',
      component: 'ApiRadioGroup',
      label: 'service',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'controller',
      component: 'ApiRadioGroup',
      label: 'controller',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'echoList',
      component: 'ApiRadioGroup',
      label: t('devOperation.developer.defGenTable.edit.echoList'),
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
      helpMessage: [t('devOperation.developer.defGenTable.overwriteIgnoreOnly')],
    },
    {
      field: 'divider-selects1',
      component: 'Divider',
      helpMessage: [t('devOperation.developer.defGenTable.edit.helpMessage.divider')],
      label: t('devOperation.developer.defGenTable.fronted'),
      colProps: {
        span: 24,
      },
    },
    {
      field: 'allFront',
      component: 'ApiRadioGroup',
      label: t('devOperation.developer.defGenTable.edit.batchSettings'),
      componentProps: ({ formActionType }) => {
        return {
          ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
          isBtn: true,
          onChange: async (value: string) => {
            const { setFieldsValue } = formActionType;
            await setFieldsValue({
              api: value,
              model: value,
              langEn: value,
              langZh: value,
              data: value,
              index: value,
              edit: value,
            });
          },
        };
      },
      colProps: {
        span: 24,
      },
    },

    {
      field: 'index',
      component: 'ApiRadioGroup',
      label: 'index',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'edit',
      component: 'ApiRadioGroup',
      label: 'edit',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'data',
      component: 'ApiRadioGroup',
      label: 'data',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'api',
      component: 'ApiRadioGroup',
      label: 'Api',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'model',
      component: 'ApiRadioGroup',
      label: 'Model',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'langEn',
      component: 'ApiRadioGroup',
      label: 'langEn',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
    },
    {
      field: 'langZh',
      component: 'ApiRadioGroup',
      label: 'langZh',
      componentProps: {
        ...enumComponentProps(DictEnum.FileOverrideStrategyEnum),
        isBtn: true,
      },
      colProps: {
        span: 24,
      },
    },
  ];
};
