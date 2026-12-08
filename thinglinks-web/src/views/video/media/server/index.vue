<template>
  <PageWrapper dense contentFullHeight>
    <BasicTable
      @register="registerTable"
      :switchFlag="switchFlag"
      @switch-change="getSwitchChange"
    >
      <!-- 使用通用卡片视图插槽 -->
      <template #cardView="{ searchData, title }">
        <BusinessCardList
          ref="cardListRef"
          :pageApi="page"
          :deleteApi="deleteSingle"
          :title="title"
          :searchData="searchData"
          nameField="name"
          :fields="cardFields"
          statusField="onlineStatus"
          :statusOnlineLabel="t('video.media.server.online')"
          :statusOfflineLabel="t('video.media.server.offline')"
          badgeField="type"
          :permissions="cardPermissions"
          :detailRouteName="detailRouteName"
          :editModal="EditModal"
          :extraActions="cardExtraActions"
          @input="getSwitchChange"
          @extraAction="handleCardExtraAction"
        >
          <template #cardImage>
            <VideoServerSvg />
          </template>
        </BusinessCardList>
      </template>
      <template #toolbar>
        <a-button
          type="primary"
          color="error"
          preIcon="ant-design:delete-outlined"
          @click="handleBatchDelete"
          v-hasAnyPermission="['video:media:server:delete']"
        >
          {{ t('common.title.delete') }}
        </a-button>
        <a-button
          type="primary"
          preIcon="ant-design:plus-outlined"
          @click="handleAdd"
          v-hasAnyPermission="['video:media:server:add']"
        >
          {{ t('common.title.add') }}
        </a-button>
        <a-button preIcon="ant-design:swap-outlined" @click="switchView">
          {{ t('common.switchView') }}
        </a-button>
      </template>
      <template #bodyCell="{ column, record }">
        <template v-if="column.dataIndex === 'action'">
          <TableAction
            :actions="[
              {
                tooltip: t('common.title.view'),
                icon: 'ant-design:search-outlined',
                onClick: handleView.bind(null, record),
              },
              {
                tooltip: t('common.title.edit'),
                icon: 'ant-design:edit-outlined',
                onClick: handleEdit.bind(null, record),
                auth: 'video:media:server:edit',
              },
              {
                tooltip: t('common.title.copy'),
                icon: 'ant-design:copy-outlined',
                onClick: handleCopy.bind(null, record),
                auth: 'video:media:server:copy',
              },
              {
                tooltip: t('video.media.server.setDefault'),
                icon: 'ant-design:star-outlined',
                ifShow: record.isDefault !== 1,
                // 设为默认就是改这条记录，沿用编辑权限；不新造权限码，免得菜单资源没配就整个按钮不显示
                auth: 'video:media:server:edit',
                popConfirm: {
                  title: t('video.media.server.setDefaultConfirm'),
                  confirm: handleSetDefault.bind(null, record),
                },
              },
              {
                tooltip: t('common.title.delete'),
                icon: 'ant-design:delete-outlined',
                color: 'error',
                auth: 'video:media:server:delete',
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
  import { defineComponent, ref, watch } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { BasicTable, useTable, TableAction } from '/@/components/Table';
  import { PageWrapper } from '/@/components/Page';
  import { useModal } from '/@/components/Modal';
  import { BusinessCardList } from '/@/components/BusinessCardList';
  import { VideoServerSvg } from '/@/components/video';
  import type { CardAction, CardField, CardPermissions } from '/@/components/BusinessCardList';
  import { handleFetchParams } from '/@/utils/thinglinks/common';
  import { ActionEnum, DictEnum } from '/@/enums/commonEnum';
  import { page, remove, deleteSingle, setDefault } from '/@/api/video/media/server';
  import { columns, searchFormSchema } from './server.data';
  import EditModal from './Edit.vue';
  import { useRouter } from 'vue-router';
  import { useDetailRoute } from '/@/hooks/web/usePage';

  export default defineComponent({
    name: 'VideoMediaServer',
    components: {
      BasicTable,
      PageWrapper,
      TableAction,
      EditModal,
      BusinessCardList,
      VideoServerSvg,
    },
    setup() {
      const { t } = useI18n();
      const { createConfirm } = useMessage();
      const { createMessage } = useMessage();
      const [registerModal, { openModal }] = useModal();
      const { push } = useRouter();
      const { detailRouteName, goDetail } = useDetailRoute();

      const switchFlag = ref<boolean>(true);
      const cardListRef = ref<any>(null);

      // 卡片视图字段配置
      const cardFields: CardField[] = [
        { label: t('video.media.server.appId'), field: 'appId', dictType: DictEnum.VIDEO_APPLICATION_SCENARIO, span: 12 },
        { label: t('video.media.server.host'), field: 'host', span: 12 },
        { label: t('video.media.server.createdTime'), field: 'createdTime' },
        { label: t('video.media.server.mediaIdentification'), field: 'mediaIdentification' },
      ];

      const cardPermissions: CardPermissions = {
        add: 'video:media:server:add',
        edit: 'video:media:server:edit',
        delete: 'video:media:server:delete',
        view: 'video:media:server:view',
      };

      // 表格
      const [registerTable, { reload, getSelectRowKeys }] = useTable({
        title: t('video.media.server.table.title'),
        api: page,
        immediate: false,
        columns: columns(),
        formConfig: {
          name: 'VideoMediaServerSearch',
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
          width: 200,
          title: t('common.column.action'),
          dataIndex: 'action',
        },
      });

      const getSwitchChange = (e) => {
        switchFlag.value = e;
      };

      function handleCopy(record: Recordable, e: Event) {
        e?.stopPropagation();
        openModal(true, { record, type: ActionEnum.COPY });
      }

      function handleAdd() {
        openModal(true, { type: ActionEnum.ADD });
      }

      function handleView(record: Recordable, e: Event) {
        e?.stopPropagation();
        goDetail(record.id);
      }

      function handleEdit(record: Recordable, e: Event) {
        e?.stopPropagation();
        openModal(true, { record, type: ActionEnum.EDIT });
      }

      function handleSuccess() {
        reload();
        cardListRef.value?.reload();
      }

      // 「哪台是默认」的表达方式与 SIP 保持一致：靠金色的 ★ 默认 标记，而不是把按钮点亮。
      // 表格用 ifShow 直接隐藏已是默认那台的按钮（SIP 同款），列里有金色 ★ 默认 列。
      // 卡片这边没有 ifShow，只能保留按钮并禁用，再把默认的置灰改成点亮（见 style 块）。
      // 注：表格里点亮按钮本身走不通——PopConfirmButton 在 disabled 时会清掉 color，
      // 而 class 透传被 useAttrs 默认排除，进不到 DOM。
      const cardExtraActions: CardAction[] = [
        {
          tooltip: t('video.media.server.setDefault'),
          icon: 'ant-design:star-outlined',
          event: 'setDefault',
          permission: 'video:media:server:edit',
          // 已是默认的那台不可点。组件对 disabled 的默认样式是置灰，
          // 下面用它暴露的 data-action-event 钩子改成点亮（见 style 块）
          disabled: (record: Recordable) => record.isDefault === 1,
        },
      ];

      const handleCardExtraAction = ({ event, record }: { event: string; record: any }) => {
        if (event === 'setDefault') {
          handleSetDefault(record);
        }
      };

      async function handleSetDefault(record: Recordable, e?: Event) {
        e?.stopPropagation();
        await setDefault(record.id);
        createMessage.success(t('video.media.server.setDefaultSuccess'));
        handleSuccess();
      }

      async function handleDeleteSingle(id: string) {
        await deleteSingle(id);
        createMessage.success(t('common.tips.deleteSuccess'));
        handleSuccess();
      }

      async function batchDelete(ids: string[]) {
        await remove(ids);
        createMessage.success(t('common.tips.deleteSuccess'));
        handleSuccess();
      }

      function handleDelete(record: Recordable, e: Event) {
        e?.stopPropagation();
        if (record?.id) {
          handleDeleteSingle(record.id);
        }
      }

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
            try {
              await batchDelete(ids);
            } catch (e) {}
          },
        });
      }

      function switchView() {
        switchFlag.value = !switchFlag.value;
      }

      watch(switchFlag, (newValue) => {
        if (newValue === false) {
          reload();
        }
      });

      return {
        t,
        page,
        deleteSingle,
        EditModal,
        cardListRef,
        detailRouteName,
        goDetail,
        registerTable,
        registerModal,
        cardFields,
        cardExtraActions,
        handleCardExtraAction,
        handleSetDefault,
        cardPermissions,
        handleView,
        handleAdd,
        handleCopy,
        handleEdit,
        handleDelete,
        handleBatchDelete,
        handleSuccess,
        switchFlag,
        getSwitchChange,
        switchView,
      };
    },
  });
</script>

<style lang="less" scoped>
  // 卡片上「已是默认节点」的星标：点亮成金色当状态指示用，同时不可点击。
  // 卡片的额外操作没有 ifShow（表格那边用 ifShow 直接隐藏），只能保持可见，
  // 所以把组件默认的「禁用即置灰」改成点亮；is-disabled 自带 pointer-events: none，
  // 这里只动观感，不动交互。
  :deep(.biz-card__action-btn[data-action-event='setDefault'].is-disabled) {
    color: @warning-color;
    opacity: 1;
  }
</style>
