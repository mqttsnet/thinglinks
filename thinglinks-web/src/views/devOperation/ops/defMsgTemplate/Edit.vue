<template>
  <BasicModal
    v-bind="$attrs"
    @register="registerModel"
    :title="t(`common.title.${type}`)"
    :maskClosable="false"
    @ok="handleSubmit"
    :keyboard="true"
  >
    <BasicForm @register="registerForm">
      <template #script="{ model, field }">
        <codemirror
          v-model="model[field]"
          :autofocus="true"
          :extensions="scriptExtensions"
          :indent-with-tab="true"
          :style="{ height: '200px' }"
          :tab-size="2"
          :placeholder="t('devOperation.ops.defMsgTemplate.scriptPlaceholder')"
        />
      </template>
      <template #content="{ model, field }">
        <codemirror
          v-model="model[field]"
          :autofocus="true"
          :extensions="contentExtensions"
          :indent-with-tab="true"
          :style="{ height: '200px' }"
          :tab-size="2"
          :placeholder="t('devOperation.ops.defMsgTemplate.contentPlaceholder')"
        />
      </template>
    </BasicForm>
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent, ref, unref } from 'vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { Codemirror } from 'vue-codemirror';
  import { java } from '@codemirror/lang-java';
  import { html } from '@codemirror/lang-html';
  import { oneDark } from '@codemirror/theme-one-dark';
  import { BasicForm, useForm } from '/@/components/Form/index';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { ActionEnum, VALIDATE_API } from '/@/enums/commonEnum';
  import { Api, save, update } from '/@/api/devOperation/ops/defMsgTemplate';
  import { getValidateRules } from '/@/api/thinglinks/common/formValidateService';
  import { customFormSchemaRules, editFormSchema } from './defMsgTemplate.data';

  export default defineComponent({
    name: '编辑消息模板维护',
    components: { BasicModal, BasicForm, Codemirror },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const type = ref<ActionEnum>(ActionEnum.ADD);
      const { createMessage } = useMessage();
      const scriptExtensions = [java(), oneDark];
      const contentExtensions = [html(), oneDark];
      const [
        registerForm,
        { setFieldsValue, getFieldsValue, resetFields, updateSchema, validate, resetSchema },
      ] = useForm({
        name: 'DefMsgTemplateEdit',
        labelWidth: 100,
        schemas: editFormSchema(type),
        showActionButtonGroup: false,
        disabled: (_) => {
          return unref(type) === ActionEnum.VIEW;
        },
        baseColProps: { span: 24 },
        actionColOptions: {
          span: 23,
        },
      });

      const [registerModel, { setModalProps: setProps, closeModal: close }] = useModalInner(
        async (data) => {
          type.value = data?.type || ActionEnum.ADD;
          setProps({ confirmLoading: false });
          await resetSchema(editFormSchema(type));
          await resetFields();

          if (unref(type) !== ActionEnum.ADD) {
            // 赋值
            const record = { ...data?.record };
            await setFieldsValue(record);
          }

          if (unref(type) !== ActionEnum.VIEW) {
            let validateApi = Api[VALIDATE_API[unref(type)]];
            await getValidateRules(validateApi, customFormSchemaRules(type, getFieldsValue)).then(
              async (rules) => {
                rules && rules.length > 0 && (await updateSchema(rules));
              },
            );
          }
        },
      );

      async function handleSubmit() {
        try {
          const params = await validate();
          setProps({ confirmLoading: true });

          if (unref(type) !== ActionEnum.VIEW) {
            if (unref(type) === ActionEnum.EDIT) {
              await update(params);
            } else {
              params.id = null;
              await save(params);
            }
            createMessage.success(t(`common.tips.${type.value}Success`));
          }
          close();
          emit('success');
        } finally {
          setProps({ confirmLoading: false });
        }
      }

      return {
        type,
        scriptExtensions,
        contentExtensions,
        t,
        registerModel,
        registerForm,
        handleSubmit,
      };
    },
  });
</script>
