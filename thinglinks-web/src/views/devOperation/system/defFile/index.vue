<template>
  <PageWrapper contentFullHeight dense>
    <BasicTable
      :titleHelpMessage="[
        t('devOperation.system.defFile.helpDebug'),
        t('devOperation.system.defFile.helpUpload'),
        t('devOperation.system.defFile.helpTable'),
      ]"
      @register="registerTable"
    >
      <template #toolbar>
        <a-button
          v-hasAnyPermission="[RoleEnum.TENANT_SYSTEM_FILE_DELETE]"
          preIcon="ant-design:delete-outlined"
          type="primary"
          @click="handleBatchDelete"
        >
          {{ t('common.title.delete') }}
        </a-button>
        <a-button
          v-hasAnyPermission="[RoleEnum.TENANT_SYSTEM_FILE_DOWNLOAD]"
          preIcon="ant-design:download-outlined"
          type="primary"
          @click="handleBatchDownload"
        >
          {{ t('common.title.download') }}
        </a-button>
        <a-button
          v-hasAnyPermission="[RoleEnum.TENANT_SYSTEM_FILE_DEBUG_UPLOAD]"
          preIcon="ant-design:upload-outlined"
          type="primary"
          @click="handleUpload"
        >
          {{ t('basic.system.baseFile.debug') }}
        </a-button>

        <BasicUpload
          v-hasAnyPermission="[RoleEnum.TENANT_SYSTEM_FILE_UPLOAD]"
          :api="uploadFile"
          :maxNumber="10"
          :maxSize="20"
          :showPreviewButton="false"
          :uploadParams="{ bizType: FileBizTypeEnum.BASE_FILE }"
          @change="handleChange"
        />
      </template>
      <template #bodyCell="{ column, record }">
        <template v-if="column.dataIndex === 'path'">
          <ThumbUrl
            :fileId="record.id"
            :fileType="record.fileType"
            :imageStyle="{ 'max-height': '104px' }"
            :originalFileName="record.originalFileName"
          />
        </template>
        <template v-if="column.dataIndex === 'action'">
          <TableAction
            :actions="[
              {
                tooltip: t('common.title.download'),
                icon: 'ant-design:download-outlined',
                auth: RoleEnum.TENANT_SYSTEM_FILE_DOWNLOAD,
                onClick: handleDownload.bind(null, record),
              },
              {
                tooltip: t('common.title.delete'),
                icon: 'ant-design:delete-outlined',
                color: 'error',
                auth: RoleEnum.TENANT_SYSTEM_FILE_DELETE,
                popConfirm: {
                  title: t('common.tips.confirmDelete'),
                  confirm: handleDelete.bind(null, record),
                },
              },
            ]"
            :stopButtonPropagation="true"
          />
        </template>
      </template>
    </BasicTable>
    <EditModal @register="registerModal" @success="handleSuccess" />
  </PageWrapper>
</template>
<script lang="ts">
  import { defineComponent } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { BasicUpload } from '/@/components/Upload';
  import { BasicTable, TableAction, useTable } from '/@/components/Table';
  import { PageWrapper } from '/@/components/Page';
  import { handleFetchParams } from '/@/utils/thinglinks/common';
  import { downloadFile } from '/@/utils/file/download.ts';
  import { FileBizTypeEnum } from '/@/enums/commonEnum';
  import { RoleEnum } from '/@/enums/roleEnum';
  import { useModal } from '/@/components/Modal';
  import ThumbUrl from '/@/components/Upload/src/ThumbUrl.vue';
  import { download, page, remove } from '/@/api/devOperation/system/defFile';
  import { uploadFile } from '/@/api/thinglinks/file/upload';
  import { columns, searchFormSchema } from './baseFile.data';
  import EditModal from './Edit.vue';

  export default defineComponent({
    // 若需要开启页面缓存，请将此参数跟菜单名保持一致
    name: '附件管理',
    components: {
      BasicTable,

      BasicUpload,
      PageWrapper,
      TableAction,
      ThumbUrl,
      EditModal,
    },
    setup() {
      const { t } = useI18n();
      const { createMessage, createConfirm } = useMessage();
      const [registerModal, { openModal }] = useModal();

      // 表格
      const [registerTable, { reload, getSelectRowKeys }] = useTable({
        title: t('devOperation.system.defFile.tableTitle'),
        api: page,
        columns: columns(),
        formConfig: {
          labelWidth: 120,
          schemas: searchFormSchema(),
          autoSubmitOnEnter: true,
          resetButtonOptions: {
            preIcon: 'ant-design:rest-outlined',
          },
          submitButtonOptions: {
            preIcon: 'ant-design:search-outlined',
          },
        },
        beforeFetch: handleFetchParams,
        useSearchForm: true,
        showTableSetting: true,
        bordered: true,
        rowKey: 'id',
        rowSelection: {
          type: 'checkbox',
          columnWidth: 40,
        },
        actionColumn: {
          width: 100,
          title: t('common.column.action'),
          dataIndex: 'action',
        },
      });

      // 弹出编辑页面
      function handleDownload(record: Recordable, e) {
        e.stopPropagation();
        if (record?.id) {
          batchDownload([record.id]);
        }
      }

      function handleBatchDownload() {
        const ids = getSelectRowKeys();
        if (!ids || ids.length <= 0) {
          createMessage.warning(t('common.tips.pleaseSelectTheData'));
          return;
        }
        createConfirm({
          iconType: 'warning',
          content: t('devOperation.system.defFile.confirmBatchDownload'),
          onOk: async () => {
            await batchDownload(ids);
          },
        });
      }

      async function batchDownload(ids: string[]) {
        const response = await download(ids);
        downloadFile(response);
        createMessage.success(t('common.tips.downloadSuccess'));
      }

      // 新增或编辑成功回调
      function handleSuccess() {
        reload();
      }

      async function batchDelete(ids: any[]) {
        await remove(ids);
        createMessage.success(t('common.tips.deleteSuccess'));
        handleSuccess();
      }

      // 点击单行删除
      function handleDelete(record: Recordable, e) {
        e.stopPropagation();
        if (record?.id) {
          batchDelete([record.id]);
        }
      }

      // 点击批量删除
      function handleBatchDelete() {
        const ids = getSelectRowKeys();
        if (!ids || ids.length <= 0) {
          createMessage.warning(t('common.tips.pleaseSelectTheData'));
          return;
        }
        createConfirm({
          iconType: 'warning',
          content: t('common.tips.confirmDelete'),
          onOk: async () => {
            await batchDelete(ids);
          },
        });
      }

      function handleUpload() {
        openModal(true, {});
      }

      return {
        t,
        registerTable,
        handleDownload,
        handleDelete,
        handleSuccess,
        handleBatchDelete,
        handleBatchDownload,
        uploadFile,
        handleChange: (list: string[]) => {
          createMessage.info(
            t('devOperation.system.defFile.uploadedCount', { count: list.length }),
          );
          handleSuccess();
        },
        FileBizTypeEnum,
        handleUpload,
        registerModal,
        RoleEnum,
      };
    },
  });
</script>
