<script setup lang="ts">
  import { computed } from 'vue';

  import { Table, TableColumn } from 'ant-design-vue';
  import { useI18n } from '/@/hooks/web/useI18n';

  const { t } = useI18n();

  interface Props {
    dataSource: any[];
  }
  const props = withDefaults(defineProps<Props>(), {
    dataSource: () => [],
  });

  function clearChildren(list: any[]) {
    return list.map((item) => {
      if (item.children?.length === 0) {
        item.children = undefined;
      }
      if (item.children?.length > 0) {
        clearChildren(item.children);
      }
      return item;
    });
  }

  const getData = computed(() => {
    return clearChildren(props.dataSource);
  });
</script>
<template>
  <Table row-key="id" size="small" :data-source="getData" bordered :pagination="false">
    <TableColumn key="name" data-index="name" :title="t('basic.open.openDoc.name')" width="200px" />
    <TableColumn
      key="type"
      data-index="type"
      :title="t('basic.open.openDoc.type')"
      width="100px"
      :max-width="100"
      ellipsis
    />
    <TableColumn
      key="required"
      data-index="required"
      :title="t('basic.open.openDoc.required')"
      width="50px"
    >
      <template #default="{ record }">
        <span :class="record.required ? 'danger' : ''">
          {{ record.required ? t('basic.open.openDoc.yes') : t('basic.open.openDoc.no') }}
        </span>
      </template>
    </TableColumn>
    <TableColumn
      key="maxLength"
      data-index="maxLength"
      :title="t('basic.open.openDoc.maxLength')"
      width="80px"
    />
    <TableColumn
      ellipsis
      key="description"
      data-index="description"
      :title="t('basic.open.openDoc.description')"
    >
      <template #default="{ record }">
        <div v-html="record.description"></div>
      </template>
    </TableColumn>
    <TableColumn
      key="example"
      data-index="example"
      :title="t('basic.open.openDoc.example')"
      width="200px"
    />
  </Table>
</template>
<style lang="scss" scoped>
  a {
    color: #409eff;
  }

  .danger {
    color: #f56c6c;
  }
</style>
