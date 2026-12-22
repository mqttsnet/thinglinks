<template>
  <BasicModal
    :keyboard="true"
    :maskClosable="false"
    :title="t('basic.base.baseDict.importDict')"
    v-bind="$attrs"
    width="80%"
    :okText="t('common.title.import')"
    @ok="handleSubmit"
    @register="registerModal"
  >
    <PageWrapper contentFullHeight dense>
      <BasicTable @register="registerTable">
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'state'">
            <Tag :color="record.state ? 'success' : 'error'">
              {{ record.state ? t('thinglinks.common.enable') : t('thinglinks.common.disable') }}
            </Tag>
          </template>
        </template>
      </BasicTable>
    </PageWrapper>
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent } from 'vue';
  import { Tag } from 'ant-design-vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { BasicTable, useTable } from '/@/components/Table';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { PageWrapper } from '/@/components/Page';
  import { handleFetchParams } from '/@/utils/thinglinks/common';
  import { page } from '/@/api/devOperation/system/defDict';
  import { importDict } from '/@/api/basic/base/baseDict';
  import { defColumns, searchFormSchema } from '../baseDict.data';

  export default defineComponent({
    // 若需要开启页面缓存，请将此参数跟菜单名保持一致
    name: 'BaseDictImportManagement',
    components: { BasicModal, BasicTable, PageWrapper, Tag },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const { createMessage } = useMessage();

      // 表格
      const [registerTable, { getSelectRowKeys }] = useTable({
        title: t('basic.base.baseDict.table.title'),
        api: page,
        columns: defColumns(),
        formConfig: {
          labelWidth: 120,
          schemas: searchFormSchema(),
        },
        beforeFetch: handleFetchParams,
        useSearchForm: true,
        showTableSetting: true,
        bordered: true,
        rowKey: 'id',
        rowSelection: {
          type: 'radio',
        },
      });

      const [registerModal, { setModalProps, closeModal }] = useModalInner(async () => {
        setModalProps({ confirmLoading: false });
      });

      async function handleSubmit() {
        try {
          setModalProps({ confirmLoading: true });
          const dictIds = getSelectRowKeys();
          if (dictIds && dictIds.length > 0) {
            await importDict(dictIds[0]);

            createMessage.success(t(`common.tips.importSuccess`));
            closeModal();
            emit('success');
          } else {
            createMessage.warn(t('basic.base.baseDict.selectDictFirst'));
          }
        } finally {
          setModalProps({ confirmLoading: false });
        }
      }

      return {
        t,
        registerTable,
        registerModal,
        handleSubmit,
      };
    },
  });
</script>
