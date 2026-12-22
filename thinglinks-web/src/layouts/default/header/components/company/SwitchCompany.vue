<template>
  <BasicModal
    :keyboard="true"
    :maskClosable="false"
    :min-height="300"
    :okText="t('component.app.toNavigate')"
    :title="t('layout.header.switchOrg')"
    v-bind="$attrs"
    width="40%"
    @ok="handleSubmit"
    @register="registerModal"
  >
    <Form
      ref="formRef"
      :label-col="{ style: { width: '80px' } }"
      :model="formData"
      class="p-4 enter-x"
    >
      <FormItem :label="t('layout.header.unit')" name="currentCompanyId">
        <Select v-model:value="formData.currentCompanyId" @change="changeCompany">
          <SelectOption
            v-for="company in formState.companyList"
            :key="company.id"
            :label="company.name"
            :value="company.id"
          >
            {{ company.name }}
          </SelectOption>
        </Select>
      </FormItem>
      <FormItem :label="t('layout.header.department')" name="currentDeptId">
        <Select v-model:value="formData.currentDeptId">
          <SelectOption
            v-for="dept in formState.deptList"
            :key="dept.id"
            :label="dept.name"
            :value="dept.id"
          >
            {{ dept.name }}
          </SelectOption>
        </Select>
      </FormItem>
    </Form>
    <Alert :message="t('layout.header.switchOrgTips.title')">
      <template #description>
        <p>{{ t('layout.header.switchOrgTips.user') }}</p>
        <p>{{ t('layout.header.switchOrgTips.employee') }}</p>
        <p>{{ t('layout.header.switchOrgTips.unit') }}</p>
        <p>{{ t('layout.header.switchOrgTips.department') }}</p>
      </template>
    </Alert>
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent, reactive } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { Alert, Form, Select } from 'ant-design-vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { useUserStore } from '/@/store/modules/user';
  import { findCompanyDept, findDeptByCompany } from '/@/api/thinglinks/common/oauth';
  import { BaseOrgResultVO } from '/@/api/basic/user/model/baseOrgModel';

  export default defineComponent({
    name: 'SwitchCompany',
    components: {
      BasicModal,
      Form,
      FormItem: Form.Item,
      Select,
      SelectOption: Select.Option,
      Alert,
    },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const { createMessage, createConfirm } = useMessage();
      const userStore = useUserStore();

      const formData = reactive({
        currentCompanyId: '',
        currentDeptId: '',
      });
      const formState = reactive({
        companyList: [] as BaseOrgResultVO[],
        deptList: [] as BaseOrgResultVO[],
      });

      const [registerModal, { setModalProps, closeModal }] = useModalInner(async () => {
        setModalProps({ confirmLoading: false });

        await loadOrg();
      });

      async function loadOrg() {
        const org = await findCompanyDept();
        formData.currentCompanyId = org.currentCompanyId;
        formData.currentDeptId = org.currentDeptId;
        formState.companyList = org.companyList;
        formState.deptList = org.deptList;
      }

      async function changeCompany(companyId: string) {
        formState.deptList = await findDeptByCompany(companyId);
        formData.currentDeptId = formState.deptList?.[0]?.id;
      }

      function switchCompanyConfirm() {
        createConfirm({
          iconType: 'warning',
          content: t('layout.header.switchOrgConfirm'),
          onOk: async () => {
            try {
              await switchCompany();
            } catch (e) {}
          },
        });
      }

      async function switchCompany() {
        const userInfo = await userStore.switchTenantAndOrg(
          formData.currentCompanyId,
          formData.currentDeptId,
        );
        if (userInfo) {
          createMessage.success(t('layout.header.switchTenantTipsContent'));
        }
      }

      async function handleSubmit() {
        try {
          setModalProps({ confirmLoading: true });
          console.log(formData);
          switchCompanyConfirm();
          emit('success');
          closeModal();
        } finally {
          setModalProps({ confirmLoading: false });
        }
      }

      return {
        t,
        registerModal,
        formData,
        formState,
        handleSubmit,
        changeCompany,
      };
    },
  });
</script>
