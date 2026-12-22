<template>
  <BasicModal
    v-bind="$attrs"
    width="70%"
    @register="registerModal"
    :title="t('devOperation.system.online.tokenList')"
    :maskClosable="false"
    @ok="handleSubmit"
    :keyboard="true"
    :showCancelBtn="false"
  >
    <BasicTable @register="registerTable">
      <template #bodyCell="{ column, record }">
        <template v-if="column.dataIndex === 'sessionTime'">
          <span>{{ record.sessionTime }}</span>
          <br />
          <b style="color: green">{{ record.sessionStr }}</b>
        </template>
        <template v-if="column.dataIndex === 'expireTime'">
          <span>{{ record.expireTime }}</span>
          <br />
          <b style="color: green">{{ record.expireStr }}</b>
        </template>
        <template v-if="column.dataIndex === 'action'">
          <TableAction
            :actions="[
              {
                label: t('devOperation.tenant.defUser.kickOff'),
                onClick: handleKickout.bind(null, record),
                auth: RoleEnum.TENANT_SYSTEM_ONLINE_KICKOUT,
              },
              {
                label: t('devOperation.tenant.defUser.logout'),
                onClick: handleLogout.bind(null, record),
                auth: RoleEnum.TENANT_SYSTEM_ONLINE_LOGOUT,
              },
            ]"
          />
        </template>
      </template>
    </BasicTable>
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent, ref } from 'vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { BasicTable, TableAction, useTable } from '/@/components/Table';
  import { getTokenSignList, kickout, logout } from '/@/api/devOperation/system/online';
  import { handleFetchParams } from '/@/utils/thinglinks/common';
  import { tokenListColumns } from './data';
  import { RoleEnum } from '/@/enums/roleEnum';

  export default defineComponent({
    name: 'Token列表',
    components: { BasicModal, BasicTable, TableAction },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const { createConfirm } = useMessage();
      const sessionId = ref<string>('');
      // 表格
      const [registerTable, { reload }] = useTable({
        title: t('devOperation.system.online.tokenList'),
        api: getTokenSignList,
        columns: tokenListColumns(),
        beforeFetch: handleFetchParams,
        searchInfo: {
          sessionId: sessionId,
        },
        useSearchForm: false,
        showTableSetting: true,
        bordered: true,
        rowKey: 'value',
        actionColumn: {
          width: 200,
          title: t('common.column.action'),
          dataIndex: 'action',
        },
      });

      const [registerModal, { setModalProps, closeModal }] = useModalInner(async (row) => {
        setModalProps({ confirmLoading: false });
        sessionId.value = row.sessionId;
        reload();
      });

      async function handleSubmit() {
        emit('success');
        closeModal();
      }

      function handleKickout(record: Recordable, e: Event) {
        e?.stopPropagation();
        createConfirm({
          iconType: 'warning',
          content: t('devOperation.system.online.confirmKickOff'),
          onOk: async () => {
            await kickout(undefined, record.value);
            reload();
          },
        });
      }

      function handleLogout(record: Recordable, e: Event) {
        e?.stopPropagation();
        createConfirm({
          iconType: 'warning',
          content: t('devOperation.system.online.confirmLogout'),
          onOk: async () => {
            await logout(undefined, record.value);
            reload();
          },
        });
      }

      return {
        t,
        registerTable,
        handleKickout,
        handleLogout,
        registerModal,
        handleSubmit,
        RoleEnum,
      };
    },
  });
</script>
