<template>
  <video
    ref="videoRef"
    class="native-player"
    :src="currentUrl"
    :style="containerStyle"
    :autoplay="autoplay"
    :muted="muted"
    :controls="controls"
    playsinline
    @playing="onPlaying"
    @pause="onPause"
    @stalled="onMediaUnavailable"
    @emptied="onMediaUnavailable"
    @error="onError"
  ></video>
</template>

<script lang="ts">
  import { computed, defineComponent, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';

  export default defineComponent({
    name: 'NativePlayer',
    props: {
      url: { type: String, default: '' },
      autoplay: { type: Boolean, default: true },
      muted: { type: Boolean, default: false },
      controls: { type: Boolean, default: true },
      width: { type: [String, Number], default: '100%' },
      height: { type: [String, Number], default: 400 },
      fillMode: { type: String as () => 'contain' | 'cover' | 'fill', default: 'contain' },
    },
    emits: [
      'ready',
      'play',
      'playing',
      'pause',
      'mediaReady',
      'mediaUnavailable',
      'error',
      'close',
    ],
    setup(props, { emit, expose }) {
      const videoRef = ref<HTMLVideoElement>();
      const currentUrl = ref(props.url);
      let destroyed = false;

      const containerStyle = computed(() => ({
        width: typeof props.width === 'number' ? `${props.width}px` : props.width,
        height: typeof props.height === 'number' ? `${props.height}px` : props.height,
        objectFit: props.fillMode,
      }));

      async function play(url?: string): Promise<void> {
        if (destroyed) return;
        if (url !== undefined && url !== currentUrl.value) {
          emit('mediaUnavailable');
          currentUrl.value = url;
        }
        if (!currentUrl.value || !videoRef.value) return;
        await nextTick();
        try {
          await videoRef.value.play();
        } catch (error) {
          emit('mediaUnavailable');
          emit('error', error);
        }
      }

      function onPlaying(): void {
        emit('play');
        emit('playing');
        emit('mediaReady');
      }

      function onPause(): void {
        emit('pause');
        emit('mediaUnavailable');
      }

      function onMediaUnavailable(): void {
        emit('mediaUnavailable');
      }

      function onError(event: Event): void {
        emit('mediaUnavailable');
        emit('error', event);
      }

      function pause(): void {
        videoRef.value?.pause();
      }

      function destroy(): void {
        if (destroyed) return;
        destroyed = true;
        if (videoRef.value) {
          videoRef.value.pause();
          videoRef.value.removeAttribute('src');
        }
        emit('mediaUnavailable');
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
        (url, previousUrl) => {
          if (url !== previousUrl) emit('mediaUnavailable');
          currentUrl.value = url;
          if (url && props.autoplay) void play();
        },
      );

      onMounted(() => {
        emit('ready');
        if (props.url && props.autoplay) void play();
      });
      onBeforeUnmount(() => destroy());

      expose({ play, pause, destroy, setVolume, fullscreen, screenshot });
      return {
        videoRef,
        currentUrl,
        containerStyle,
        onPlaying,
        onPause,
        onMediaUnavailable,
        onError,
      };
    },
  });
</script>

<style lang="less" scoped>
  .native-player {
    display: block;
    background: #000;
    border-radius: 4px;
  }
</style>
