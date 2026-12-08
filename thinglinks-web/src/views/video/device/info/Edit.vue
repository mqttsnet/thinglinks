<template>
  <BasicModal
    v-bind="$attrs"
    @register="registerModel"
    :title="t(`common.title.${type}`)"
    :maskClosable="false"
    @ok="handleSubmit"
    :keyboard="true"
  >
    <BasicForm @register="registerForm" @field-value-change="handleFieldValueChange" />
    <Collapse v-show="showGb28181Config" v-model:activeKey="gb28181ActiveKeys" class="mt-3">
      <CollapsePanel key="gb28181" :forceRender="true">
        <template #header>
          <div>
            <div>{{ t('video.device.info.gb28181Config') }}</div>
            <div class="text-xs text-secondary">
              {{ t('video.device.info.gb28181ConfigHelp') }}
            </div>
          </div>
        </template>
        <BasicForm @register="registerGb28181Form" />
      </CollapsePanel>
    </Collapse>
  </BasicModal>
</template>
<script lang="ts">
  import { defineComponent, ref, unref } from 'vue';
  import { Collapse, CollapsePanel } from 'ant-design-vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { BasicForm, useForm } from '/@/components/Form/index';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { ActionEnum, VALIDATE_API } from '/@/enums/commonEnum';
  import { Api, save, update } from '/@/api/video/device/info';
  import type { Gb28181DeviceConfig } from '/@/api/video/device/model/infoModel';
  import { getValidateRules } from '/@/api/thinglinks/common/formValidateService';
  import { customFormSchemaRules, editFormSchema, gb28181FormSchema } from './info.data';
  import {
    createGb28181FormState,
    isGb28181AccessProtocol,
    packDeviceProtocolConfig,
  } from './gb28181Form';

  export default defineComponent({
    name: 'VideoDeviceInfoEdit',
    components: { BasicModal, BasicForm, Collapse, CollapsePanel },
    emits: ['success', 'register'],
    setup(_, { emit }) {
      const { t } = useI18n();
      const type = ref<ActionEnum>(ActionEnum.ADD);
      const showGb28181Config = ref(false);
      const gb28181ActiveKeys = ref<string[]>([]);
      const { createMessage } = useMessage();
      let rawGb28181: Gb28181DeviceConfig = {};

      const [registerForm, { setFieldsValue, resetFields, updateSchema, validate, resetSchema }] =
        useForm({
          name: 'VideoDeviceInfoEdit',
          labelWidth: 180,
          schemas: editFormSchema(type),
          showActionButtonGroup: false,
          disabled: (_) => {
            return unref(type) === ActionEnum.VIEW;
          },
          baseColProps: { span: 11 },
          actionColOptions: {
            span: 22,
          },
        });

      const [
        registerGb28181Form,
        {
          setFieldsValue: setGb28181FieldsValue,
          resetFields: resetGb28181Fields,
          validate: validateGb28181,
        },
      ] = useForm({
        name: 'VideoDeviceGb28181ConfigEdit',
        labelWidth: 150,
        schemas: gb28181FormSchema(),
        showActionButtonGroup: false,
        disabled: (_) => {
          return unref(type) === ActionEnum.VIEW;
        },
        baseColProps: { span: 11 },
        actionColOptions: {
          span: 22,
        },
      });

      const [registerModel, { setModalProps: setProps, closeModal: close }] = useModalInner(
        async (data) => {
          type.value = data?.type || ActionEnum.ADD;
          rawGb28181 = {};
          showGb28181Config.value = false;
          gb28181ActiveKeys.value = [];
          setProps({ confirmLoading: false });
          await resetSchema(editFormSchema(type));
          await resetFields();
          await resetGb28181Fields();

          const record = { ...(data?.record || {}) };
          const gb28181State = createGb28181FormState(record.protocolConfig);
          rawGb28181 = gb28181State.rawGb28181;
          showGb28181Config.value = isGb28181AccessProtocol(record.accessProtocol);
          await setGb28181FieldsValue(gb28181State.values);

          if (unref(type) !== ActionEnum.ADD) {
            // 赋值：把嵌套的 protocolConfig.streamSource 拍平成 streamSourceXxx 字段供表单使用
            const src = record?.protocolConfig?.streamSource || {};
            record.streamSourceUrl = src.url;
            record.streamSourceUsername = src.username;
            record.streamSourcePath = src.streamPath;
            record.streamSourceRtpType = src.rtpType ?? '0';
            record.streamSourcePlaybackTemplate = src.playbackUrlTemplate;
            record.streamSourcePlaybackTimeFormat = src.playbackTimeFormat;
            await setFieldsValue(record);
          }

          if (unref(type) !== ActionEnum.VIEW) {
            let validateApi = Api[VALIDATE_API[unref(type)]];
            await getValidateRules(validateApi, customFormSchemaRules(type)).then(async (rules) => {
              rules && rules.length > 0 && (await updateSchema(rules));
            });
          }
        },
      );

      function handleFieldValueChange(field: string, value: unknown) {
        if (field === 'accessProtocol') {
          showGb28181Config.value = isGb28181AccessProtocol(value);
          if (!showGb28181Config.value) {
            gb28181ActiveKeys.value = [];
          }
        }
      }

      async function handleSubmit() {
        try {
          const mainValues = await validate();
          const gb28181Values = isGb28181AccessProtocol(mainValues.accessProtocol)
            ? await validateGb28181()
            : {};
          const params = packDeviceProtocolConfig({ ...mainValues, ...gb28181Values }, rawGb28181);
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
        t,
        showGb28181Config,
        gb28181ActiveKeys,
        registerModel,
        registerForm,
        registerGb28181Form,
        handleFieldValueChange,
        handleSubmit,
      };
    },
  });
</script>
