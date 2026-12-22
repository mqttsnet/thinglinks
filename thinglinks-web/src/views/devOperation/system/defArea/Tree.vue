<template>
  <div class="bg-white m-4 mr-2 overflow-hidden">
    <div class="m-4">
      <a-button
        @click="handleAdd()"
        preIcon="ant-design:plus-outlined"
        v-hasAnyPermission="[RoleEnum.SYSTEM_AREA_ADD]"
        class="mr-2"
        >{{ t('common.title.addRoot') }}</a-button
      >
      <a-button
        @click="handleBatchDelete()"
        v-hasAnyPermission="[RoleEnum.SYSTEM_AREA_DELETE]"
        preIcon="ant-design:delete-outlined"
        class="mr-2"
        >{{ t('common.title.delete') }}</a-button
      >
    </div>
    <BasicTree
      :title="t('devOperation.system.defArea.table.title')"
      toolbar
      checkable
      search
      checkStrictly
      :actionList="actionList"
      :beforeRightClick="getRightMenuList"
      :clickRowToExpand="false"
      :treeData="treeData"
      :loadData="handleLoadData"
      @select="handleSelect"
      ref="treeRef"
    />
  </div>
</template>
<script lang="ts">
  import { defineComponent, onMounted, ref, unref, h } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { RoleEnum } from '/@/enums/roleEnum';
  import {
    BasicTree,
    TreeItem,
    TreeActionItem,
    TreeActionType,
    ContextMenuItem,
  } from '/@/components/Tree';
  import { findNodeByKey } from '/@/utils/helper/treeHelper';
  import { tree, remove } from '/@/api/devOperation/system/defArea';

  export default defineComponent({
    name: 'DefAreaManagement',
    components: { BasicTree },

    emits: ['select', 'edit', 'add'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const { createMessage, createConfirm } = useMessage();
      const treeRef = ref<Nullable<TreeActionType>>(null);
      const treeData = ref<TreeItem[]>([]);

      function getTree() {
        const tree = unref(treeRef);
        if (!tree) {
          throw new Error(t('devOperation.system.defArea.treeLoadFailed'));
        }
        return tree;
      }

      onMounted(() => {
        fetch();
      });

      const LEVEL_MAP: Record<string, string> = {
        '10': '20', // 省、直辖市
        '20': '30', // 地市
        '30': '40', // 区县
        '40': '50', // 乡镇
      };
      const ROOT_PARENT_ID = '0';
      const ROOT_LEVEL = '20';

      function formatNodes(list: any[] = [], fallbackLevel = ROOT_LEVEL) {
        return list.map((item: any) => {
          const { ...rest } = item;
          const level = String(rest.level ?? fallbackLevel);
          return {
            ...rest,
            key: rest.id,
            title: rest.name,
            level,
            isLeaf: !LEVEL_MAP[level],
            children: undefined,
          } as TreeItem;
        });
      }

      function getNextLevel(level: string) {
        return LEVEL_MAP[String(level)];
      }

      // 加载数据
      async function fetch() {
        const result = (await tree({
          parentId: ROOT_PARENT_ID,
          level: ROOT_LEVEL,
        })) as unknown as TreeItem[];
        treeData.value = formatNodes(result, ROOT_LEVEL);
        // ！！需要首次进入时获取省市两级，则放开下面代码
        // setTimeout(() => {
        //   getTree().filterByLevel(2);
        // }, 0);
      }

      async function handleLoadData(treeNode: TreeItem) {
        if (treeNode.children && treeNode.children.length) {
          return treeNode.children;
        }
        const currentLevel = String(treeNode.level ?? ROOT_LEVEL);
        const nextLevel = getNextLevel(currentLevel);
        if (!nextLevel) {
          return [];
        }
        const result = (await tree({
          parentId: treeNode.id,
          level: nextLevel,
        })) as unknown as TreeItem[];
        const children = formatNodes(result, nextLevel);
        const target = findNodeByKey(treeNode.id, treeData.value);
        if (target) {
          target.children = children;
          treeData.value = [...treeData.value];
        }
        return children;
      }

      // 选择节点
      function handleSelect(keys: any) {
        if (keys[0]) {
          const node = findNodeByKey(keys[0], treeData.value);
          const parent = findNodeByKey(node?.parentId, treeData.value);
          emit('select', parent, node);
        }
      }

      // 悬停图标
      const actionList: TreeActionItem[] = [
        {
          auth: RoleEnum.SYSTEM_AREA_ADD,
          render: (node) => {
            return h(
              'a',
              {
                class: 'ml-2',
                onClick: (e: Event) => {
                  e?.stopPropagation();
                  e?.preventDefault();
                  emit('add', findNodeByKey(node.id, treeData.value));
                },
              },
              t('common.title.add'),
            );
          },
        },
        {
          auth: RoleEnum.SYSTEM_AREA_EDIT,
          render: (node) => {
            return h(
              'a',
              {
                class: 'ml-2',
                onClick: (e: Event) => {
                  e?.stopPropagation();
                  e?.preventDefault();
                  const current = findNodeByKey(node?.id, treeData.value);
                  const parent = findNodeByKey(node?.parentId, treeData.value);
                  emit('edit', parent, current);
                },
              },
              t('common.title.edit'),
            );
          },
        },
        {
          auth: RoleEnum.SYSTEM_AREA_DELETE,
          render: (node) => {
            return h(
              'a',
              {
                class: 'ml-2',
                onClick: (e: Event) => {
                  e?.stopPropagation();
                  e?.preventDefault();
                  batchDelete([node.id]);
                },
              },
              t('common.title.delete'),
            );
          },
        },
      ];

      // 右键菜单
      function getRightMenuList(node: any): ContextMenuItem[] {
        return [
          {
            label: t('common.title.addChildren'),
            auth: [RoleEnum.SYSTEM_AREA_ADD],
            handler: () => {
              emit('add', findNodeByKey(unref(node).id, treeData.value));
            },
            icon: 'ant-design:plus-outlined',
          },
          {
            label: t('common.title.edit'),
            auth: [RoleEnum.SYSTEM_AREA_EDIT],
            handler: () => {
              const current = findNodeByKey(unref(node)?.id, treeData.value);
              const parent = findNodeByKey(unref(node)?.parentId, treeData.value);
              emit('edit', parent, current);
            },
            icon: 'ant-design:edit-outlined',
          },
          {
            label: t('common.title.delete'),
            auth: [RoleEnum.SYSTEM_AREA_DELETE],
            handler: () => {
              batchDelete([unref(node).id]);
            },
            icon: 'ant-design:delete-outlined',
          },
        ];
      }

      // 执行批量删除
      async function batchDelete(ids: string[]) {
        createConfirm({
          iconType: 'warning',
          content: t('devOperation.system.defArea.confirmDeleteTree'),
          onOk: async () => {
            await remove(ids);
            createMessage.success(t('common.tips.deleteSuccess'));
            fetch();
          },
        });
      }

      // 点击树外面的 新增
      function handleAdd() {
        const root = findNodeByKey('0', treeData.value) || { id: '0', level: '10' };
        emit('add', root);
      }

      // 点击树外面的 批量删除
      function handleBatchDelete() {
        const { checked } = getTree().getCheckedKeys() as {
          checked: string[];
          halfChecked: string[];
        };
        if (!checked || checked.length <= 0) {
          createMessage.warning(t('common.tips.pleaseSelectTheData'));
          return;
        }
        batchDelete(checked);
      }

      return {
        t,
        treeRef,
        treeData,
        fetch,
        handleLoadData,
        handleAdd,
        handleBatchDelete,
        getRightMenuList,
        actionList,
        handleSelect,
        RoleEnum,
      };
    },
  });
</script>
