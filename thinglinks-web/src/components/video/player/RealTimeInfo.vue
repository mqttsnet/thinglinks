<template>
  <div class="real-time-info">
    <div>
      <div class="label">{{ t('video.media.proxy.playUrl') }}{{ t('common.colon') }}</div>
      <a-input :value="sharedUrls.page" disabled>
        <template #addonAfter>
          <SvgIcon name="copy" @click="copy(sharedUrls.page)" />
        </template>
      </a-input>
    </div>
    <div>
      <div class="label">iframe{{ t('common.colon') }}</div>
      <a-input :value="sharedUrls.iframe" disabled>
        <template #addonAfter>
          <SvgIcon name="copy" @click="copy(sharedUrls.iframe)" />
        </template>
      </a-input>
    </div>
    <div>
      <div class="label">{{ t('video.media.proxy.resourceUrl') }}{{ t('common.colon') }}</div>
      <a-input :value="videoUrl || ''" disabled>
        <template #addonBefore>
          <a-select :value="t('video.media.proxy.moreUrl')" :dropdown-match-select-width="false">
            <a-select-option
              v-for="[label, value] in resourceUrls"
              :key="label"
              :value="value"
              @click="copy(value)"
            >
              {{ value }}
            </a-select-option>
          </a-select>
        </template>
        <template #addonAfter>
          <SvgIcon name="copy" @click="copy(videoUrl || '')" />
        </template>
      </a-input>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue';
  import SvgIcon from '/@/components/Icon/src/SvgIcon.vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { handleCopyTextV2 } from '/@/utils/thinglinks/common';

  const props = defineProps<{
    videoUrl?: string | null;
    urlMap?: Record<string, string | null | undefined>;
  }>();
  const { t } = useI18n();

  const sharedUrls = computed(() => {
    const encodedUrl = encodeURIComponent(props.videoUrl || '');
    const page = `${window.location.origin}/#/play/wasm/${encodedUrl}`;
    return {
      page,
      iframe: `<iframe src="${page}"></iframe>`,
    };
  });

  const resourceUrls = computed(() =>
    Object.entries(props.urlMap || {}).filter(
      (entry): entry is [string, string] => typeof entry[1] === 'string' && !!entry[1],
    ),
  );

  function copy(value: string): void {
    handleCopyTextV2(value);
  }
</script>

<style scoped lang="less">
  .real-time-info {
    .label {
      margin: 8px 0;
    }
  }
</style>
