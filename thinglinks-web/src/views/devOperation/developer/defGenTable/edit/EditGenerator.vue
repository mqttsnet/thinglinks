<template>
  <BasicForm @register="registerBasicForm">
    <template #resetBefore>
      <a-button :loading="loading" class="mr-2" type="default" @click="downloadFront">
        {{ t('devOperation.developer.defGenTable.downloadFrontend') }}
      </a-button>
      <a-button :loading="loading" class="mr-2" type="default" @click="downloadFrontSoybean">
        {{ t('devOperation.developer.defGenTable.downloadFrontendSoybean') }}
      </a-button>
      <a-button :loading="loading" class="mr-2" type="default" @click="downloadFrontVben5">
        {{ t('devOperation.developer.defGenTable.downloadFrontendVben5') }}
      </a-button>
      <a-button :loading="loading" class="mr-2" type="default" @click="downloadBackend">
        {{ t('devOperation.developer.defGenTable.downloadBackend') }}
      </a-button>
    </template>
    <template #submitBefore>
      <a-button :loading="loading" class="mr-2" type="primary" @click="generatorFront">
        {{ t('devOperation.developer.defGenTable.generatorFrontend') }}
      </a-button>
      <a-button :loading="loading" class="mr-2" type="primary" @click="generatorFrontSoybean">
        {{ t('devOperation.developer.defGenTable.generatorFrontendSoybean') }}
      </a-button>
      <a-button :loading="loading" class="mr-2" type="primary" @click="generatorFrontVben5">
        {{ t('devOperation.developer.defGenTable.generatorFrontendVben5') }}
      </a-button>
    </template>
  </BasicForm>
</template>
<script lang="ts">
  import { defineComponent, ref, unref } from 'vue';
  import { BasicForm, useForm } from '/@/components/Form/index';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { blobToObj } from '/@/utils/thinglinks/common';
  import { downloadFile } from '/@/utils/file/download.ts';
  import {
    downloadZip,
    generatorCode,
    getDefFileOverrideStrategy,
    getFieldTemplate,
  } from '/@/api/devOperation/developer/defGenTable';
  import { generatorCodeFormSchema } from './defGenTableEditGenerator.data';
  import { TemplateEnum } from '/@/enums/biz/tenant';

  export default defineComponent({
    name: '代码生成',
    components: {
      BasicForm,
    },
    setup(_) {
      const { t } = useI18n();
      const { createMessage } = useMessage();
      const fieldTemplate = ref<Recordable>({});
      const tableIdListRef = ref<string[]>([]);
      const loading = ref<boolean>(false);

      const [registerBasicForm, { validate, setFieldsValue, setProps }] = useForm({
        name: 'generator',
        labelWidth: 100,
        schemas: generatorCodeFormSchema(),
        showActionButtonGroup: true,
        baseColProps: { span: 8 },
        actionColOptions: {
          span: 24,
          style: {
            textAlign: 'center',
          },
        },
        showResetButton: false,
        submitButtonOptions: {
          text: t('devOperation.developer.defGenTable.generatorBackend'),
        },
        submitFunc: generatorBackend,
      });

      async function loadDetail(tableId: string) {
        let tableIdList;
        if (tableId.includes(',')) {
          tableIdList = tableId.split(',');
        } else {
          tableIdList = [tableId];
        }
        tableIdListRef.value = tableIdList;

        const ft = await getFieldTemplate(TemplateEnum.WEB_PLUS);
        fieldTemplate.value = ft;
        const defFileOverrideStrategy = await getDefFileOverrideStrategy();
        setFieldsValue(defFileOverrideStrategy);
      }

      function setLoading(load: boolean) {
        setProps({ submitButtonOptions: { loading: load }, resetButtonOptions: { loading: load } });
        loading.value = load;
      }

      async function download(template: TemplateEnum) {
        setLoading(true);
        try {
          const response = await downloadZip(unref(tableIdListRef), template);
          if (response) {
            downloadFile(response);
            createMessage.success(t('common.tips.downloadSuccess'));
          } else {
            createMessage.error(t('devOperation.developer.defGenTable.downloadFailed'));
          }
        } catch (e: any) {
          const obj = (await blobToObj(e?.response?.data)) as any;
          createMessage.error(obj.msg);
        } finally {
          setLoading(false);
        }
      }

      async function generator(template: TemplateEnum) {
        try {
          setLoading(true);
          const params = await validate();
          const fileOverrideConfig = {};
          for (const key in params) {
            fileOverrideConfig[fieldTemplate.value[key]] = params[key];
          }

          const defGenVo = { ids: unref(tableIdListRef), template, fileOverrideConfig };
          await generatorCode(defGenVo);

          createMessage.success(t('devOperation.developer.defGenTable.codeView'));
        } finally {
          setLoading(false);
        }
      }

      async function downloadBackend() {
        await download(TemplateEnum.BACKEND);
      }

      async function generatorBackend() {
        await generator(TemplateEnum.BACKEND);
      }

      async function generatorFront() {
        await generator(TemplateEnum.WEB_PLUS);
      }
      async function generatorFrontSoybean() {
        await generator(TemplateEnum.WEB_SOYBEAN);
      }

      async function generatorFrontVben5() {
        await generator(TemplateEnum.WEB_VBEN5);
      }

      async function downloadFront() {
        await download(TemplateEnum.WEB_PLUS);
      }
      async function downloadFrontSoybean() {
        await download(TemplateEnum.WEB_SOYBEAN);
      }

      async function downloadFrontVben5() {
        await download(TemplateEnum.WEB_VBEN5);
      }

      return {
        t,
        registerBasicForm,
        loadDetail,
        validate,
        downloadFront,
        downloadFrontSoybean,
        downloadFrontVben5,
        generatorFront,
        generatorFrontSoybean,
        generatorFrontVben5,
        downloadBackend,
        loading,
      };
    },
  });
</script>
