<template>
  <PageWrapper contentFullHeight dense>
    <BasicTable @register="registerTable">
      <template #bodyCell="{ column, record }">
        <template v-if="column.dataIndex === 'action'">
          <TableAction
            :actions="[
              {
                tooltip: t('devOperation.tenant.defTenant.unbind'),
                icon: 'ant-design:unlock-outlined',
                color: 'error',
                auth: RoleEnum.TENANT_TENANT_VIEW_UNBIND,
                popConfirm: {
                  title: t('devOperation.tenant.defTenant.unbindMsg'),
                  confirm: handleUnBind.bind(null, record),
                },
              },
            ]"
            :stopButtonPropagation="true"
          />
        </template>
      </template>
    </BasicTable>
  </PageWrapper>
</template>
<script lang="ts">
  import { defineComponent, onMounted, ref } from 'vue';
  import { useRouter } from 'vue-router';
  import { BasicTable, TableAction, useTable } from '/@/components/Table';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { PageWrapper } from '/@/components/Page';
  import { handleFetchParams } from '/@/utils/thinglinks/common';
  import { RoleEnum } from '/@/enums/roleEnum';
  import { pageUser } from '/@/api/devOperation/tenant/defUser';
  import { userListColumns, userListSearchFormSchema } from './tenantView.data';
  import { bindUser } from '/@/api/basic/user/baseEmployee';

  export default defineComponent({
    // 若需要开启页面缓存，请将此参数跟菜单名保持一致
    name: 'TenantUserList',
    components: { BasicTable, PageWrapper, TableAction },
    setup() {
      const { t } = useI18n();

      const { currentRoute } = useRouter();
      const { createMessage } = useMessage();

      const tenantId = ref<string>('');

      // 表格
      const [registerTable, { reload }] = useTable({
        title: t('devOperation.tenant.defTenant.user.title'),
        api: pageUser,
        columns: userListColumns(),
        formConfig: {
          labelWidth: 120,
          schemas: userListSearchFormSchema(),
          baseColProps: { xs: 24, sm: 12, md: 12, lg: 12, xl: 8 },
          autoSubmitOnEnter: true,
          resetButtonOptions: {
            preIcon: 'ant-design:rest-outlined',
          },
          submitButtonOptions: {
            preIcon: 'ant-design:search-outlined',
          },
          alwaysShowLines: 1,
        },
        beforeFetch: handleFetchParams,
        immediate: false,
        searchInfo: {
          tenantId,
        },
        defSort: {
          sort: '',
          order: '',
        },
        useSearchForm: true,
        showTableSetting: true,
        bordered: true,
        rowKey: 'id',
        clickToRowSelect: false,
        rowSelection: {
          type: 'checkbox',
        },
        actionColumn: {
          width: 100,
          title: t('common.column.action'),
          dataIndex: 'action',
        },
      });

      onMounted(() => {
        const { params } = currentRoute.value;
        const id = params.id as string;
        tenantId.value = id;
        reload();
      });

      // 新增或编辑成功回调
      function handleSuccess() {
        reload();
      }

      async function handleUnBind(record) {
        if (!tenantId.value) {
          createMessage.warn(t('devOperation.tenant.defTenant.reloadPage'));
          return;
        }
        const userIdList = [record.id];

        if (userIdList && userIdList.length > 0) {
          const params = {
            tenantId: tenantId.value,
            userIdList,
            isBind: false,
          };
          await bindUser(params);
          createMessage.success(t('devOperation.tenant.defTenant.bindSuccess'));

          reload();
        } else {
          createMessage.warn(t('devOperation.tenant.defTenant.selectUser'));
        }
      }

      return {
        t,
        registerTable,
        handleSuccess,
        handleUnBind,
        RoleEnum,
      };
    },
  });
</script>
