<template>
  <CollapseContainer :canExpan="false" :title="t('thinglinks.profile.loginLog.loginLog')">
    <a-timeline mode="left">
      <a-timeline-item v-for="(item, index) of loginLogList" :key="index">
        <Card :title="`${t('thinglinks.profile.loginLog.loginDate')} ${item.createdTime}`">
          <p>
            <Icon icon="ant-design:link-outlined" />
            {{ t('devOperation.system.defLoginLog.requestIp') }}{{ t('common.colon')
            }}{{ item.requestIp }}
          </p>
          <p>
            <Icon icon="ant-design:environment-outlined" />
            {{ t('devOperation.system.defLoginLog.location') }}{{ t('common.colon')
            }}{{ item.location }}
          </p>
          <p>
            <Icon icon="ant-design:chrome-filled" />
            {{ t('devOperation.system.defLoginLog.browser') }}{{ t('common.colon')
            }}{{ item.browser }}
          </p>
          <p>
            <Icon icon="ant-design:windows-outlined" />
            {{ t('devOperation.system.defLoginLog.operatingSystem') }}{{ t('common.colon')
            }}{{ item.operatingSystem }}
          </p>
        </Card>
      </a-timeline-item>
    </a-timeline>
  </CollapseContainer>
</template>
<script lang="ts">
  import { defineComponent, onMounted, ref } from 'vue';
  import { Card, Timeline } from 'ant-design-vue';
  import { Icon } from '/@/components/Icon';
  import { CollapseContainer } from '/@/components/Container/index';
  import { useUserStore } from '/@/store/modules/user';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { anyonePage } from '/@/api/basic/system/baseLoginLog';

  export default defineComponent({
    name: 'MyLoginLog',
    components: {
      CollapseContainer,
      [Timeline.name]: Timeline,
      [Timeline.Item.name]: Timeline.Item,
      Card,
      Icon,
    },
    setup() {
      const loginLogList = ref<any[]>([]);
      const userStore = useUserStore();
      const { t } = useI18n();
      onMounted(async () => {
        const list = await anyonePage({
          current: 1,
          size: 10,
          model: { userId: userStore.getUserInfo.id },
        });
        loginLogList.value = list.records;
      });

      return {
        loginLogList,
        t,
      };
    },
  });
</script>
<style lang="less" scoped>
  .extra {
    float: right;
    margin-top: 10px;
    margin-right: 30px;
  }
</style>
