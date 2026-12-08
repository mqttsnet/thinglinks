<template>
  <div class="webrtc-player" :style="containerStyle">
    <video
      ref="videoRef"
      autoplay
      playsinline
      :muted="muted"
      class="webrtc-player__video"
      @playing="handlePlaying"
      @pause="handlePause"
      @stalled="handleMediaUnavailable"
      @emptied="handleMediaUnavailable"
    ></video>
    <div v-if="loading" class="webrtc-player__loading" role="status" aria-live="polite">
      <a-spin :tip="t('video.player.webrtc.connecting')" />
    </div>
    <div v-if="errorMessage" class="webrtc-player__error" role="alert">
      <Icon icon="ant-design:warning-outlined" :size="24" color="#ff4d4f" />
      <span>{{ errorMessage }}</span>
    </div>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
  import { Icon } from '/@/components/Icon';
  import { useI18n } from '/@/hooks/web/useI18n';
  import {
    WebRtcExchangeError,
    WebRtcPlayExchange,
    type WebRtcExchangeErrorCode,
  } from './webrtcExchange';

  const props = defineProps({
    url: { type: String, default: '' },
    width: { type: [String, Number], default: '100%' },
    height: { type: [String, Number], default: '100%' },
    autoplay: { type: Boolean, default: true },
    muted: { type: Boolean, default: true },
  });

  const emit = defineEmits([
    'ready',
    'play',
    'playing',
    'pause',
    'mediaReady',
    'mediaUnavailable',
    'error',
    'close',
  ]);
  const { t } = useI18n();
  const videoRef = ref<HTMLVideoElement>();
  const loading = ref(false);
  const errorMessage = ref('');
  const exchange = new WebRtcPlayExchange();

  const containerStyle = computed(() => ({
    width: typeof props.width === 'number' ? `${props.width}px` : props.width,
    height: typeof props.height === 'number' ? `${props.height}px` : props.height,
  }));

  const errorKeys: Record<WebRtcExchangeErrorCode, string> = {
    PCMA_UNAVAILABLE: 'video.player.webrtc.pcmaUnavailable',
    INVALID_PCMA_OFFER: 'video.player.webrtc.pcmaUnavailable',
    OFFER_FAILED: 'video.player.webrtc.exchangeFailed',
    HTTP_ERROR: 'video.player.webrtc.exchangeFailed',
    INVALID_ANSWER: 'video.player.webrtc.invalidAnswer',
    NETWORK_ERROR: 'video.player.webrtc.exchangeFailed',
    ANSWER_APPLY_FAILED: 'video.player.webrtc.invalidAnswer',
  };

  function reportError(code: WebRtcExchangeErrorCode | 'DISCONNECTED'): void {
    const key = code === 'DISCONNECTED' ? 'video.player.webrtc.disconnected' : errorKeys[code];
    errorMessage.value = t(key);
    loading.value = false;
    emit('error', { code, message: errorMessage.value });
  }

  function showMissingUrl(): void {
    errorMessage.value = t('video.player.missingUrl');
    loading.value = false;
  }

  async function play(url?: string): Promise<void> {
    const playUrl = url || props.url;
    if (!playUrl || !videoRef.value) {
      showMissingUrl();
      return;
    }
    loading.value = true;
    errorMessage.value = '';
    try {
      const result = await exchange.play(playUrl, videoRef.value, {
        onMediaReady: () => {
          loading.value = false;
          errorMessage.value = '';
          emit('mediaReady');
        },
        onMediaUnavailable: () => emit('mediaUnavailable'),
        onConnectionError: () => reportError('DISCONNECTED'),
      });
      if (result === 'active') {
        emit('ready');
      }
    } catch (error) {
      const code = error instanceof WebRtcExchangeError ? error.code : 'NETWORK_ERROR';
      reportError(code);
    }
  }

  function handlePlaying(): void {
    exchange.refreshMediaReadiness();
    emit('playing');
    emit('play');
  }

  function handlePause(): void {
    emit('pause');
    exchange.markMediaUnavailable();
  }

  function handleMediaUnavailable(): void {
    exchange.markMediaUnavailable();
  }

  function pause(): void {
    videoRef.value?.pause();
  }

  function destroy(): void {
    exchange.destroy();
    if (videoRef.value) videoRef.value.srcObject = null;
    loading.value = false;
    errorMessage.value = '';
    emit('close');
  }

  function setVolume(volume: number): void {
    if (videoRef.value) videoRef.value.volume = Math.max(0, Math.min(1, volume));
  }

  function fullscreen(): void {
    void videoRef.value?.requestFullscreen?.();
  }

  function screenshot(filename?: string): void {
    if (!videoRef.value) return;
    const canvas = document.createElement('canvas');
    canvas.width = videoRef.value.videoWidth;
    canvas.height = videoRef.value.videoHeight;
    canvas.getContext('2d')?.drawImage(videoRef.value, 0, 0);
    const link = document.createElement('a');
    link.download = `${filename || 'snapshot'}.png`;
    link.href = canvas.toDataURL('image/png');
    link.click();
  }

  watch(
    () => props.url,
    (newUrl) => {
      if (!newUrl) {
        exchange.destroy();
        showMissingUrl();
      } else if (props.autoplay) {
        void play(newUrl);
      } else {
        exchange.destroy();
        loading.value = false;
        errorMessage.value = '';
      }
    },
  );

  onMounted(() => {
    if (props.url && props.autoplay) {
      void play(props.url);
    } else if (!props.url) {
      showMissingUrl();
    }
  });

  onBeforeUnmount(() => destroy());

  defineExpose({ play, pause, destroy, setVolume, fullscreen, screenshot });
</script>

<style lang="less" scoped>
  .webrtc-player {
    position: relative;
    background: #000;

    &__video {
      width: 100%;
      height: 100%;
      object-fit: contain;
      background: #000;
    }

    &__loading,
    &__error {
      position: absolute;
      top: 0;
      left: 0;
      width: 100%;
      height: 100%;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 8px;
      background: rgba(0, 0, 0, 0.6);
      color: #fff;
      font-size: 13px;
    }
  }
</style>
