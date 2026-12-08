<template>
  <BasicModal
    v-bind="$attrs"
    @register="registerModel"
    :title="modalTitle"
    :maskClosable="false"
    @ok="handleSubmit"
    :keyboard="true"
  >
    <BasicForm @register="registerForm" />
  </BasicModal>
</template>
<script lang="ts">
  import { computed, defineComponent, ref, unref } from 'vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { BasicForm, useForm } from '/@/components/Form/index';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { ActionEnum } from '/@/enums/commonEnum';
  import { changeToken, save } from '/@/api/devOperation/sop/sopDocApp';
  import { SopDocAppResultVO } from '/@/api/devOperation/sop/model/sopDocAppModel';
  import { editFormSchema } from './sopDocInfo.data';

  export default defineComponent({
    name: '新增应用',
    components: { BasicModal, BasicForm },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const type = ref<ActionEnum>(ActionEnum.ADD);
      const { createMessage, createConfirm } = useMessage();
      // 编辑态保留当前应用，用于对比 token 是否真的变了、以及成功后回到同一个页签
      const record = ref<SopDocAppResultVO>({});
      // 已有的文档应用列表，用于编辑时做 token 撞车校验
      const appList = ref<SopDocAppResultVO[]>([]);

      const modalTitle = computed(() =>
        unref(type) === ActionEnum.ADD
          ? t('devOperation.sop.sopDocInfo.addDocApp')
          : t('devOperation.sop.sopDocInfo.editDocApp'),
      );

      const [registerForm, { setFieldsValue, resetFields, validate, resetSchema }] = useForm({
        name: 'SopDocInfoEdit',
        schemas: editFormSchema(type),
        showActionButtonGroup: false,
        layout: 'vertical',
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
          record.value = {};
          appList.value = data?.apps || [];

          if (unref(type) !== ActionEnum.ADD) {
            // 赋值
            record.value = { ...data?.record };
            await setFieldsValue(unref(record));
          }
        },
      );

      async function handleSubmit() {
        const params = await validate();

        if (unref(type) === ActionEnum.ADD) {
          setProps({ confirmLoading: true });
          try {
            await save(params);
            createMessage.success(t(`common.tips.${type.value}Success`));
            close();
            emit('success', '');
          } finally {
            setProps({ confirmLoading: false });
          }
          return;
        }

        const current = unref(record);
        // token 没变就不用白跑一趟：后端也会短路，但这里先拦掉能少弹一次确认框
        if (params.token === current.token) {
          close();
          return;
        }
        // 后端也会校验，这里先拦一道是为了能把撞车的应用名报出来，省一次 Torna 往返
        const conflict = unref(appList).find(
          (app) => app.token === params.token && app.id !== current.id,
        );
        if (conflict) {
          createMessage.warning(
            t('devOperation.sop.sopDocInfo.tokenConflict', { value: conflict.appName }),
          );
          return;
        }

        // 换 token 会清空这个应用下的所有文档，不可撤销，先让用户确认
        createConfirm({
          iconType: 'warning',
          title: t('common.tips.tips'),
          content: t('devOperation.sop.sopDocInfo.changeTokenConfirm', {
            value: current.appName,
          }),
          onOk: async () => {
            setProps({ confirmLoading: true });
            try {
              // 一个接口搞定：后端在同一个事务里清空旧文档（含文档内容）、
              // 用新 token 回填应用名称、再按新模块重新同步
              await changeToken({ id: current.id as string, token: params.token });
              createMessage.success(t(`common.tips.${type.value}Success`));
              close();
              emit('success', current.id);
            } finally {
              setProps({ confirmLoading: false });
            }
          },
        });
      }

      return { type, t, modalTitle, registerModel, registerForm, handleSubmit };
    },
  });
</script>
