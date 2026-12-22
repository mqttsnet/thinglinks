import { VxeGridPropTypes } from '/@/components/VxeTable';
import { useI18n } from '/@/hooks/web/useI18n';
const { t } = useI18n();
export const paramTableColumns = (emit: any, tableRef: any): VxeGridPropTypes.Columns => {
  return [
    {
      title: t('devOperation.ops.defMsgTemplate.seq'),
      field: 'seq',
      type: 'seq',
      fixed: 'left',
      width: '50',
      align: 'center',
    },
    {
      title: t('devOperation.ops.defMsgTemplate.paramName'),
      field: 'key',
      showOverflow: 'tooltip',
      align: 'center',
      editRender: {
        name: 'AInput',
        placeholder: t('devOperation.ops.defMsgTemplate.clickToInput'),
        events: {
          change: () => {
            const recordset = tableRef.value?.getRecordset();
            emit('change', recordset.insertRecords);
            emit('update:value', recordset.insertRecords);
          },
        },
      },
    },
    {
      title: t('devOperation.ops.defMsgTemplate.paramValue'),
      field: 'value',
      showOverflow: 'tooltip',
      align: 'center',
      editRender: {
        name: 'AInput',
        placeholder: t('devOperation.ops.defMsgTemplate.clickToInput'),
        events: {
          change: () => {
            const recordset = tableRef.value?.getRecordset();
            emit('change', recordset.insertRecords);
            emit('update:value', recordset.insertRecords);
          },
        },
      },
    },
    {
      width: 160,
      title: t('devOperation.ops.defMsgTemplate.action'),
      align: 'center',
      slots: { default: 'action' },
      fixed: 'right',
    },
  ];
};

export const recipientTableColumns = (emit: any, tableRef: any): VxeGridPropTypes.Columns => {
  return [
    {
      title: t('devOperation.ops.defMsgTemplate.seq'),
      field: 'seq',
      type: 'seq',
      fixed: 'left',
      width: '50',
      align: 'center',
    },
    {
      title: t('thinglinks.common.receiveBy'),
      field: 'recipient',
      showOverflow: 'tooltip',
      align: 'center',
      editRender: {
        name: 'AInput',
        placeholder: t('devOperation.ops.defMsgTemplate.clickToInput'),
        events: {
          change: () => {
            const recordset = tableRef.value?.getRecordset();
            emit('change', recordset.insertRecords);
            emit('update:value', recordset.insertRecords);
          },
        },
      },
    },
    {
      title: t('devOperation.ops.defMsgTemplate.ext'),
      field: 'ext',
      showOverflow: 'tooltip',
      align: 'center',
      editRender: {
        name: 'AInput',
        placeholder: t('devOperation.ops.defMsgTemplate.clickToInput'),
        events: {
          change: () => {
            const recordset = tableRef.value?.getRecordset();
            emit('change', recordset.insertRecords);
            emit('update:value', recordset.insertRecords);
          },
        },
      },
    },
    {
      width: 160,
      title: t('devOperation.ops.defMsgTemplate.action'),
      align: 'center',
      slots: { default: 'action' },
      fixed: 'right',
    },
  ];
};
