<script setup lang="ts">
  import { onMounted, ref } from 'vue';
  import Axios from 'axios';
  import MarkdownEditor from '/@/components/open/markdown-editor';
  import { useLocale } from '/@/locales/useLocale';

  const { getLocale } = useLocale();
  const value = ref('');
  onMounted(() => {
    const file = getLocale.value === 'en-US' ? 'sign.en-US.md' : 'sign.md';
    Axios.get(`/static/md/${file}`).then((resp) => {
      value.value = resp.data;
    });
  });
</script>
<template>
  <MarkdownEditor :model-value="value" readonly />
</template>
