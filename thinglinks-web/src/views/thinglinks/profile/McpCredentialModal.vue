<template>
  <BasicModal
    v-bind="$attrs"
    @register="registerModal"
    :title="title"
    :maskClosable="false"
    :keyboard="false"
    @ok="handleSubmit"
  >
    <BasicForm @register="registerForm" />
  </BasicModal>
</template>
<script lang="ts">
  import { computed, defineComponent, ref, unref } from 'vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { BasicForm, useForm } from '/@/components/Form';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { ActionEnum } from '/@/enums/commonEnum';
  import { create, update } from '/@/api/basic/system/defMcpCredential';
  import { editFormSchema, loadScopeOptions, SCOPE_ALL, SCOPE_CUSTOM } from './mcpCredential.data';

  export default defineComponent({
    name: 'McpCredentialModal',
    components: { BasicModal, BasicForm },
    // created 携带新建结果（明文凭证 + 客户端配置），由父组件弹出展示
    emits: ['success', 'created', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const { createMessage } = useMessage();
      const type = ref<ActionEnum>(ActionEnum.ADD);

      const title = computed(() =>
        unref(type) === ActionEnum.ADD
          ? t('thinglinks.profile.mcpCredential.create')
          : t('thinglinks.profile.mcpCredential.editTitle'),
      );

      const [registerForm, { setFieldsValue, resetFields, validate }] = useForm({
        name: 'mcpCredentialForm',
        labelWidth: 100,
        showActionButtonGroup: false,
        schemas: editFormSchema(type),
        baseColProps: { span: 24 },
      });

      const [registerModal, { setModalProps, closeModal }] = useModalInner(async (data) => {
        type.value = data?.type ?? ActionEnum.ADD;
        await resetFields();
        setModalProps({ confirmLoading: false });
        await loadScopeOptions();
        if (unref(type) === ActionEnum.EDIT) {
          // 库里存的是 '*' 或逗号分隔的码，表单是「模式 + 勾选项」两段，进出各转一次
          const scope = data.record?.scope;
          const custom = !!scope && scope !== SCOPE_ALL;
          await setFieldsValue({
            id: data.record?.id,
            name: data.record?.name,
            scopeMode: custom ? SCOPE_CUSTOM : SCOPE_ALL,
            scopeCodes: custom ? scope.split(',') : [],
          });
        }
      });

      async function handleSubmit() {
        try {
          const params = await validate();
          setModalProps({ confirmLoading: true });
          const scope = toScope(params);
          if (unref(type) === ActionEnum.ADD) {
            const created = await create({ ...params, scope });
            emit('created', created);
          } else {
            await update({ id: params.id, name: params.name, scope });
            createMessage.success(t('common.tips.updateSuccess'));
          }
          closeModal();
          emit('success');
        } catch (error) {
        } finally {
          setModalProps({ confirmLoading: false });
        }
      }

      /**
       * 表单的「模式 + 勾选项」两段合成后端的一个字段。
       *
       * <p>选「全部」时提交 '*' 而不是把当前所有码列出来：两者语义不同，
       * 前者在将来新增能力域时自动包含，后者不会。
       */
      function toScope(params: Recordable): string {
        return params.scopeMode === SCOPE_CUSTOM ? (params.scopeCodes ?? []).join(',') : SCOPE_ALL;
      }

      return { registerForm, registerModal, handleSubmit, title };
    },
  });
</script>
