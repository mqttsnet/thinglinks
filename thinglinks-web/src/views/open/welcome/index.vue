<script setup lang="ts">
  import { useRouter } from 'vue-router';

  import { Button, Card, Result } from 'ant-design-vue';
  import { useI18n } from '/@/hooks/web/useI18n';

  const { t } = useI18n();
  const { replace } = useRouter();
  function handleLogin() {
    replace({ path: '/login' });
  }

  function handleDoc() {
    replace({ path: '/doc/api' });
  }
  function handleHome() {
    replace({ path: '/home/welcome' });
  }
</script>
<template>
  <Card class="h-full">
    <Result
      :title="t('basic.open.openDoc.welcomeTitle')"
      status="404"
      :sub-title="t('basic.open.openDoc.welcomeSubtitle')"
    >
      <template #extra>
        <Button type="primary" @click="handleHome">{{ t('basic.open.openDoc.applyKeys') }}</Button>
        <Button type="primary" @click="handleLogin">{{ t('basic.open.openDoc.goLogin') }}</Button>
        <Button @click="handleDoc">{{ t('basic.open.openDoc.readDocs') }}</Button>
      </template>
    </Result>
  </Card>
</template>
