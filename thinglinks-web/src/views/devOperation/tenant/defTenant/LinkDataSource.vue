<template>
  <BasicDrawer
    v-bind="$attrs"
    @register="registerDrawer"
    showFooter
    width="30%"
    :maskClosable="false"
    :title="t('devOperation.tenant.defTenant.initOtherDataSource')"
    @ok="handleSubmit"
  >
    <BasicForm @register="registerForm">
      <template
        v-for="servicePrefix in state.serviceMap"
        :key="servicePrefix"
        #[servicePrefix]="{ model }"
      >
        <Tag :color="state[servicePrefix] ? 'success' : 'error'">
          {{
            state[servicePrefix]
              ? t('devOperation.tenant.defTenant.linked')
              : t('devOperation.tenant.defTenant.unlinked')
          }}
        </Tag>
        <a-button
          type="link"
          v-if="!state[servicePrefix]"
          @click="linkDataSource(servicePrefix, model)"
          :loading="state.loading[servicePrefix]"
          >{{ t('devOperation.tenant.defTenant.linkNow') }}</a-button
        >
      </template>
    </BasicForm>
  </BasicDrawer>
</template>
<script lang="ts">
  import { defineComponent, reactive } from 'vue';
  import { Tag } from 'ant-design-vue';
  import { BasicDrawer, useDrawerInner } from '/@/components/Drawer';
  import { BasicForm, useForm } from '/@/components/Form/index';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { useI18n } from '/@/hooks/web/useI18n';

  import {
    checkDs,
    initConnect,
    findOnlineServicePrefix,
    updateStatus,
  } from '/@/api/devOperation/tenant/tenant';
  import { linkFormSchema } from './tenant.data';
  import { TenantStatusEnum } from '/@/enums/biz/tenant';

  export default defineComponent({
    name: 'TenantLinkDataSource',
    components: { BasicDrawer, BasicForm, Tag },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { createMessage, createWarningModal } = useMessage();
      const { t } = useI18n();
      const state = reactive<Recordable>({
        serviceMap: {},
        loading: {},
      });

      const [
        registerForm,
        { setFieldsValue, resetFields, resetSchema, appendSchemaByField, validate },
      ] = useForm({
        labelWidth: 150,
        schemas: linkFormSchema(),
        showActionButtonGroup: false,
        actionColOptions: {
          span: 23,
        },
        baseColProps: { span: 24 },
      });

      const [registerDrawer, { setDrawerProps, closeDrawer, changeLoading }] = useDrawerInner(
        async (data) => {
          try {
            changeLoading(true);
            await resetSchema(linkFormSchema());
            await resetFields();
            const record = { ...data.record };
            await setFieldsValue({
              ...record,
            });
            const serviceMap = await findOnlineServicePrefix();
            state.serviceMap = serviceMap;
            for (const serviceName in serviceMap) {
              const servicePrefix = serviceMap[serviceName];
              if (servicePrefix === 'gateway') {
                state[servicePrefix] = await checkDs('', record.id);
              } else {
                state[servicePrefix] = await checkDs(servicePrefix, record.id);
              }
              appendSchemaByField(
                {
                  field: `${serviceName}`,
                  component: 'Input',
                  label: `${serviceName}`,
                  slot: `${servicePrefix}`,
                },
                '',
              );
            }
          } finally {
            changeLoading(false);
          }
        },
      );

      async function linkDataSource(servicePrefix: string, tenant: Recordable) {
        try {
          state.loading[servicePrefix] = true;
          if (servicePrefix === 'gateway') {
            state[servicePrefix] = await initConnect('', tenant.id);
          } else {
            state[servicePrefix] = await initConnect(servicePrefix, tenant.id);
          }
          createMessage.success(
            t('devOperation.tenant.defTenant.dataSourceConnected', {
              result: state[servicePrefix],
            }),
          );
        } finally {
          state.loading[servicePrefix] = false;
        }
      }

      async function handleSubmit() {
        try {
          setDrawerProps({ confirmLoading: true });
          const params = await validate();
          if (params.status !== TenantStatusEnum.NORMAL) {
            const { serviceMap } = state;
            let flag = true;
            for (const serviceName in serviceMap) {
              const servicePrefix = serviceMap[serviceName];

              flag = flag && state[servicePrefix];
            }

            if (flag) {
              params.status = TenantStatusEnum.NORMAL;
              await updateStatus(params);
              createWarningModal({
                title: t('devOperation.tenant.defTenant.linkSuccess'),
                content: t('devOperation.tenant.defTenant.allLinkedMsg'),
              });
            }
          }

          closeDrawer();
          emit('success');
        } finally {
          setDrawerProps({ confirmLoading: false });
        }
      }

      return { t, state, registerDrawer, registerForm, handleSubmit, linkDataSource };
    },
  });
</script>
