<template>
  <BasicModal
    :keyboard="true"
    :maskClosable="false"
    :title="t(`common.title.move`)"
    v-bind="$attrs"
    @ok="handleSubmit(false)"
    @register="registerModal"
  >
    <template #centerFooter>
      <a-button @click="moveToRoot">
        {{ t('devOperation.application.defResource.moveToRoot') }}
      </a-button>
    </template>
    <BasicTree
      ref="treeRef"
      :clickRowToExpand="false"
      :loading="treeLoading"
      :title="titleRef"
      :treeData="treeData"
      checkStrictly
      highlight
      search
      toolbar
      @select="handleSelect"
    >
      <template #titleBefore="item">
        <template v-if="item.echoMap?.resourceType">
          <Tag :color="getResourceTagColor(item?.resourceType, item.isHidden)">
            {{ item.echoMap?.resourceType }}
          </Tag>
        </template>
      </template>
    </BasicTree>
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent, ref, unref } from 'vue';
  import { Tag } from 'ant-design-vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { BasicTree, TreeActionType, TreeItem } from '/@/components/Tree';
  import { move, tree } from '/@/api/devOperation/application/defResource';
  import { getResourceTagColor } from '/@/utils/color';
  import { eachTree } from '/@/utils/helper/treeHelper';

  export default defineComponent({
    name: 'ResourceMove',
    components: { BasicModal, BasicTree, Tag },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const { createMessage, createConfirm } = useMessage();
      const treeRef = ref<Nullable<TreeActionType>>(null);
      const titleRef = ref<string>('');
      const current = ref<any>({});
      const treeData = ref<TreeItem[]>([]);
      const treeLoading = ref<boolean>(false);

      function getTree() {
        const tree = unref(treeRef);
        if (!tree) {
          throw new Error(t('devOperation.application.defResource.treeLoadFailed'));
        }
        return tree;
      }

      const [registerModal, { setModalProps, closeModal }] = useModalInner(async (data) => {
        setModalProps({ confirmLoading: false });
        titleRef.value = '';
        getTree().setSelectedKeys([]);

        current.value = data?.current;
        titleRef.value = `${t('common.title.move')}：【${data?.current.name}】`;
        treeData.value = (await tree({
          applicationId: data.applicationId,
        })) as unknown as TreeItem[];

        eachTree(
          treeData.value,
          (item, parent) => {
            item.key = item.id;

            item.keyLinks = [...(parent.keyLinks || []), item.id];
            item.disabled =
              item.id === unref(current).parentId ||
              item.id === unref(current).id ||
              item.treePath.includes('/' + unref(current).id + '/');
            if (item.id === unref(current).parentId) {
              item.title =
                t(item.name) + t('devOperation.application.defResource.cannotMoveToParent');
            } else if (item.id === unref(current).id) {
              item.title =
                t(item.name) + t('devOperation.application.defResource.cannotMoveToSelf');
            } else if (item.treePath.includes('/' + unref(current).id + '/')) {
              item.title =
                t(item.name) + t('devOperation.application.defResource.cannotMoveToDescendant');
            } else {
              item.title = t(item.name);
            }

            item.slots = { titleBefore: 'titleBefore' };
            return item;
          },
          {},
        );
        setTimeout(() => {
          getTree().filterByLevel(2);
        }, 0);
      });

      async function handleSubmit(isMoveRoot = false) {
        try {
          setModalProps({ confirmLoading: true });
          const id = unref(current).id;
          if (!id) {
            createMessage.error(t('devOperation.application.defResource.pleaseSelectNode'));
            return;
          }
          const keys = getTree().getSelectedKeys();
          let parentId = keys?.[0] as string;
          let title = '';

          if (!isMoveRoot) {
            let node = {} as TreeItem;
            if (keys != null) {
              node = getTree().getSelectedNode(keys[0]) as TreeItem;
            }
            const targetName = node
              ? node?.name
              : t('devOperation.application.defResource.rootNode');
            title = t('devOperation.application.defResource.confirmMoveToNode', {
              name: unref(current).name,
              targetName,
            });
          } else {
            parentId = '';
            title = t('devOperation.application.defResource.confirmMoveToRoot', {
              name: unref(current).name,
            });
          }

          createConfirm({
            iconType: 'warning',
            content: title,
            onOk: async () => {
              try {
                await move(unref(current).id, parentId);
                createMessage.success(t('devOperation.application.defResource.moveSuccess'));
                closeModal();
                emit('success');
              } catch (e) {}
            },
          });
        } finally {
          setModalProps({ confirmLoading: false });
        }
      }

      function moveToRoot() {
        handleSubmit(true);
      }

      function handleSelect(keys: string[]) {
        console.log(keys);
      }

      return {
        t,
        registerModal,
        treeRef,
        treeData,
        treeLoading,
        getResourceTagColor,
        handleSelect,
        handleSubmit,
        moveToRoot,
        titleRef,
      };
    },
  });
</script>
