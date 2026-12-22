<script lang="ts" setup>
  import { onMounted, ref } from 'vue';

  import { Card, Table, TableColumn } from 'ant-design-vue';

  import { BasicTitle } from '/@/components/Basic';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useLocale } from '/@/locales/useLocale';
  import Axios from 'axios';

  const { t } = useI18n();
  const { getLocale } = useLocale();
  const tableData = ref<any[]>([]);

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

  onMounted(() => {
    const file = getLocale.value === 'en-US' ? 'code.en-US.json' : 'code.json';
    Axios.get(`/static/json/${file}`, {
      responseType: 'text',
    }).then((resp) => {
      tableData.value = clearChildren(resp.data);
    });
  });
</script>
<template>
  <Card>
    <BasicTitle span h2>{{ t('basic.open.openDoc.errorCodes') }}</BasicTitle>
    <div class="isp-info mt-2">
      <Table
        row-key="id"
        size="small"
        v-if="tableData.length > 0"
        :data-source="tableData"
        bordered
        :pagination="false"
        default-expand-all-rows
      >
        <TableColumn key="code" title="code" data-index="code" width="200px" />
        <TableColumn key="msg" title="msg" data-index="msg" width="200px" />
        <TableColumn
          key="sub_code"
          :title="t('basic.open.openDoc.subCode')"
          data-index="sub_code"
          width="250"
        />
        <TableColumn :title="t('basic.open.openDoc.subMsg')" data-index="sub_msg" key="sub_msg" />
        <TableColumn
          :title="t('basic.open.openDoc.solution')"
          data-index="solution"
          key="solution"
        />
      </Table>
    </div>
  </Card>
</template>
