<template>
  <BasicModal
    v-bind="$attrs"
    :okText="t('common.binding')"
    @register="registerModal"
    :title="t('devOperation.tenant.defTenant.bindUserTip')"
    @ok="handleSubmit"
    :maskClosable="false"
    :keyboard="true"
    defaultFullscreen
    width="80%"
  >
    <BasicTable @register="registerTable" />
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent, ref } from 'vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { BasicTable, useTable } from '/@/components/Table';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { handleFetchParams } from '/@/utils/thinglinks/common';
  import { findNotUserByTenantId } from '/@/api/devOperation/tenant/defUser';
  import { userColumns, userSearchFormSchema } from './tenant.data';
  import { bindUser } from '/@/api/basic/user/baseEmployee';

  export default defineComponent({
    name: 'BindUserModal',
    components: { BasicModal, BasicTable },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const tenantId = ref<string>('');
      const { createMessage } = useMessage();
      const [registerTable, { reload, getSelectRowKeys, clearSelectedRowKeys }] = useTable({
        title: t('devOperation.tenant.defTenant.nonEmployeeUsers'),
        api: findNotUserByTenantId,
        columns: userColumns,
        formConfig: {
          labelWidth: 120,
          schemas: userSearchFormSchema,
          baseColProps: { xs: 24, sm: 12, md: 12, lg: 12, xl: 8 },
          autoSubmitOnEnter: true,
          resetButtonOptions: {
            preIcon: 'ant-design:rest-outlined',
          },
          submitButtonOptions: {
            preIcon: 'ant-design:search-outlined',
          },
        },
        beforeFetch: handleFetchParams,
        searchInfo: {
          tenantId,
        },
        pagination: {
          pageSize: 10,
        },
        useSearchForm: true,
        showTableSetting: true,
        bordered: true,
        immediate: false,
        canResize: false,
        rowKey: 'id',
        rowSelection: {
          type: 'checkbox',
        },
      });

      const [registerModal, { setModalProps, closeModal }] = useModalInner(async (data) => {
        setModalProps({ confirmLoading: false });
        clearSelectedRowKeys();
        tenantId.value = data.record.id;
        reload();
      });

      async function handleSubmit() {
        try {
          setModalProps({ confirmLoading: true });
          const userIdList = getSelectRowKeys();

          if (userIdList && userIdList.length > 0) {
            const params = {
              tenantId: tenantId.value,
              userIdList,
              isBind: true,
            };
            await bindUser(params);
            createMessage.success(t('devOperation.tenant.defTenant.bindSuccess'));
            closeModal();
            emit('success');
          } else {
            createMessage.warn(t('devOperation.tenant.defTenant.selectUser'));
          }
        } finally {
          setModalProps({ confirmLoading: false });
        }
      }

      return { t, registerModal, registerTable, handleSubmit };
    },
  });
</script>
