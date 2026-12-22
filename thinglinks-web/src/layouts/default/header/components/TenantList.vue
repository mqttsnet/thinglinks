<template>
  <div :class="[prefixCls, `${prefixCls}--${theme}`]">
    <Dropdown placement="bottomLeft" v-if="getTenantList && getTenantList.length > 0">
      <div :title="getCurrentTenant?.name" :class="[tenantNameCls]">
        {{ getTenantName(getCurrentTenant) }} <DownOutlined />
      </div>
      <template #overlay>
        <Menu
          @click="switchTenantConfirm"
          :class="[`${prefixCls}--menu`, `${prefixCls}--menu--${theme}`]"
        >
          <MenuItem
            v-for="tenant in getTenantList"
            :key="tenant.id"
            :disabled="disabledItem(tenant)"
            :title="tenant.name"
          >
            {{ getTenantName(tenant) }}

            <a-button
              type="link"
              size="small"
              v-if="!tenant.isDefault"
              @click="setDefaults(tenant, $event)"
            >
              {{ t('layout.header.setAsDefault') }}
            </a-button>
          </MenuItem>
        </Menu>
      </template>
    </Dropdown>
    <span v-else :class="[tenantNameCls]">{{ t('layout.header.noEnterprise') }}</span>
  </div>
</template>
<script lang="ts">
  import { defineComponent, computed, unref } from 'vue';
  import { Dropdown, Menu } from 'ant-design-vue';
  import { MenuInfo } from 'ant-design-vue/lib/menu/src/interface';
  import { DownOutlined } from '@ant-design/icons-vue';
  import { propTypes } from '/@/utils/propTypes';
  import { useDesign } from '/@/hooks/web/useDesign';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useUserStore } from '/@/store/modules/user';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { updateDefaultTenant } from '/@/api/thinglinks/common/oauth';

  export default defineComponent({
    name: 'TenantList',
    components: { Dropdown, DownOutlined, Menu, MenuItem: Menu.Item },
    props: {
      theme: propTypes.oneOf(['dark', 'light']),
    },
    setup() {
      const { prefixCls, prefixVar } = useDesign('layout-tenant-list');
      const tenantNameCls = `${prefixVar}-layout-tenant-name`;

      const userStore = useUserStore();
      const { t } = useI18n();
      const { createMessage, createConfirm } = useMessage();

      // 我拥有的企业
      const getTenantList = computed(() => userStore.getUserInfo?.tenantList);
      // 当前企业id
      const currentTenantId = computed(() => userStore.getTenantId);
      // 当前企业
      const getCurrentTenant = computed(() => {
        return userStore.getUserInfo?.tenantList?.find(
          (item) => item.id === unref(currentTenantId),
        );
      });

      function getTenantName(tenant: Recordable) {
        if (!tenant) {
          return '';
        }
        const name = tenant?.name?.length > 10 ? tenant?.name?.substr(0, 10) + '...' : tenant?.name;
        const strList = [name];
        if (!tenant.state) {
          // 企业被禁用
          strList.push(t('layout.header.disabledTips'));
        } else if (!tenant.employeeState) {
          // 员工被禁用
          strList.push(t('layout.header.disabledTips'));
        } else if (tenant.isDefault) {
          // 默认企业
          strList.push(t('layout.header.defaultTips'));
        }
        return strList.join(' ');
      }

      function disabledItem(tenant: Recordable) {
        return !tenant.state || !tenant.employeeState || unref(currentTenantId) === tenant.id;
      }
      function switchTenantConfirm({ key }: MenuInfo) {
        const tanant = userStore.getUserInfo?.tenantList?.find((item) => item.id === key);
        if (!tanant) {
          createMessage.error(t('layout.header.switchTenantTips'));
          throw Error(t('layout.header.switchTenantTips'));
        }
        if (!tanant.state) {
          createMessage.error(t('layout.header.tenantDisabledTips'));
          throw Error(t('layout.header.tenantDisabledTips'));
        }

        if (!tanant.employeeState) {
          createMessage.error(t('layout.header.employeeDisabledTips'));
          throw Error(t('layout.header.employeeDisabledTips'));
        }

        createConfirm({
          iconType: 'warning',
          content: t('layout.header.switchTenantConfirmTips', { value: tanant?.name }),
          onOk: async () => {
            try {
              await switchTenant(key as string);
            } catch (e) {}
          },
        });
      }

      async function switchTenant(tenantId: string) {
        const userInfo = await userStore.switchTenantAndOrg(tenantId, '', '');
        if (userInfo) {
          createMessage.success(t('layout.header.switchTenantTipsContent'));
        }
      }
      async function setDefaults(tenant: Recordable, e: Event) {
        e?.stopPropagation();
        e?.preventDefault();
        createConfirm({
          iconType: 'warning',
          title: t('layout.header.setDefaultConfirm', { value: tenant?.name }),
          content: t('layout.header.setDefaultConfirmContent'),
          onOk: async () => {
            try {
              await updateDefaultTenant(tenant.id as string);
              userStore.getUserInfoAction();
            } catch (e) {}
          },
        });
      }

      return {
        t,
        prefixCls,
        tenantNameCls,
        switchTenantConfirm,
        getTenantName,
        getTenantList,
        getCurrentTenant,
        disabledItem,
        setDefaults,
      };
    },
  });
</script>
<style lang="less">
  @prefix-cls: ~'@{namespace}-layout-tenant-list';
  @tenantName-cls: ~'@{namespace}-layout-tenant-name';
  @tenantList-item-normal-color: rgba(0, 0, 0, 0.85);

  .@{prefix-cls} {
    display: flex;
    padding: 0 8px;
    align-items: center;

    &--light {
      .@{tenantName-cls} {
        color: @tenantList-item-normal-color;
      }
    }

    &--dark {
      .@{tenantName-cls} {
        color: rgb(255 255 255 / 60%);
      }
    }
  }
</style>
