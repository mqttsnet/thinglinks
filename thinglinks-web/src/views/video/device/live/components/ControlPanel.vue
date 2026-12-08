<template>
  <div class="control-panel">
    <!-- Active Cell Info -->
    <div v-if="activeSource" class="control-panel__header">
      <div
        class="control-panel__header-icon"
        :class="`control-panel__header-icon--${activeSource.sourceType}`"
      >
        <Icon :icon="sourceIcon" :size="18" />
      </div>
      <div class="control-panel__header-info">
        <span class="control-panel__header-name">{{ sourceName }}</span>
        <span class="control-panel__header-type">{{ sourceTypeLabel }}</span>
      </div>
    </div>
    <div v-else class="control-panel__empty">
      <Icon icon="ant-design:select-outlined" :size="32" color="#d4dbe4" />
      <span>{{ t('video.device.live.control.selectCell') }}</span>
    </div>

    <!-- Player Type Switch -->
    <div v-if="activeSource" class="control-panel__section">
      <div class="control-panel__section-title">
        <Icon icon="ant-design:play-circle-outlined" :size="14" />
        {{ t('video.device.live.playerType') }}
      </div>
      <a-radio-group
        :value="playerType"
        size="small"
        button-style="solid"
        @change="(e: any) => $emit('update:playerType', e.target.value)"
        class="control-panel__player-switch"
      >
        <a-radio-button value="jessibuca">Jessibuca</a-radio-button>
        <a-radio-button value="flv">FLV</a-radio-button>
        <a-radio-button value="hls">HLS</a-radio-button>
        <a-radio-button value="webrtc" :disabled="webrtcDisabled">WebRTC</a-radio-button>
      </a-radio-group>
      <div v-if="webrtcDisabled" class="control-panel__player-hint">
        {{ t('video.device.live.webrtc.disabled') }}
      </div>
    </div>

    <!-- PTZ Control (only for device channels with PTZ capability) -->
    <div v-if="showPtz" class="control-panel__section">
      <div class="control-panel__section-title">
        <Icon icon="ant-design:control-outlined" :size="14" />
        {{ t('video.device.live.ptz.title') }}
      </div>
      <div class="control-panel__ptz-grid">
        <a-button size="small" @click="handlePtz('up_left')"
          ><Icon icon="ant-design:arrow-up-outlined" :size="12" style="transform: rotate(-45deg)"
        /></a-button>
        <a-button size="small" @click="handlePtz('up')"
          ><Icon icon="ant-design:arrow-up-outlined" :size="12"
        /></a-button>
        <a-button size="small" @click="handlePtz('up_right')"
          ><Icon icon="ant-design:arrow-up-outlined" :size="12" style="transform: rotate(45deg)"
        /></a-button>
        <a-button size="small" @click="handlePtz('left')"
          ><Icon icon="ant-design:arrow-left-outlined" :size="12"
        /></a-button>
        <a-button size="small" type="primary" shape="circle" @click="handlePtz('stop')"
          ><Icon icon="ant-design:stop-outlined" :size="12"
        /></a-button>
        <a-button size="small" @click="handlePtz('right')"
          ><Icon icon="ant-design:arrow-right-outlined" :size="12"
        /></a-button>
        <a-button size="small" @click="handlePtz('down_left')"
          ><Icon icon="ant-design:arrow-down-outlined" :size="12" style="transform: rotate(45deg)"
        /></a-button>
        <a-button size="small" @click="handlePtz('down')"
          ><Icon icon="ant-design:arrow-down-outlined" :size="12"
        /></a-button>
        <a-button size="small" @click="handlePtz('down_right')"
          ><Icon icon="ant-design:arrow-down-outlined" :size="12" style="transform: rotate(-45deg)"
        /></a-button>
      </div>
      <div class="control-panel__ptz-zoom">
        <a-button size="small" block @click="handlePtz('zoom_in')">
          <Icon icon="ant-design:zoom-in-outlined" :size="12" />
          {{ t('video.device.live.ptz.zoomIn') }}
        </a-button>
        <a-button size="small" block @click="handlePtz('zoom_out')">
          <Icon icon="ant-design:zoom-out-outlined" :size="12" />
          {{ t('video.device.live.ptz.zoomOut') }}
        </a-button>
      </div>
      <div class="control-panel__ptz-speed">
        <span>{{ t('video.device.live.ptz.speed') }}</span>
        <a-slider v-model:value="ptzSpeed" :min="1" :max="255" :step="1" size="small" />
      </div>
    </div>

    <!-- Push-to-talk: preconditions differ per protocol, see getTalkDisabledReason. -->
    <div v-if="activeSource" class="control-panel__section control-panel__talk">
      <div class="control-panel__section-title">
        <Icon icon="ant-design:audio-outlined" :size="14" />
        {{ t('video.device.live.talk.title') }}
      </div>
      <a-select
        v-if="microphoneOptions.length"
        :value="selectedAudioInputId"
        :options="microphoneOptions"
        :disabled="talkState === 'requesting' || talkState === 'talking'"
        size="small"
        class="control-panel__microphone"
        :aria-label="t('video.device.live.talk.microphone')"
        @change="handleMicrophoneChange"
      />
      <button
        type="button"
        data-testid="talk-ptt"
        class="control-panel__talk-button"
        :class="[
          `control-panel__talk-button--${talkState}`,
          { 'control-panel__talk-button--held': holdActive },
        ]"
        :disabled="talkControlDisabled"
        :aria-pressed="holdActive"
        :aria-busy="talkState === 'requesting'"
        :aria-describedby="talkDisabledReason ? 'talk-disabled-reason' : undefined"
        @pointerdown="handlePointerDown"
        @pointerup="handlePointerRelease"
        @pointercancel="handlePointerRelease"
        @lostpointercapture="handlePointerRelease"
        @keydown="handleTalkKeyDown"
        @keyup="handleTalkKeyUp"
        @blur="releaseHold"
        @contextmenu.prevent
      >
        <Icon icon="ant-design:audio-filled" :size="18" />
        <span>{{ talkButtonLabel }}</span>
        <span v-if="talkState === 'talking'" class="control-panel__talk-elapsed">
          {{ formattedTalkElapsed }}
        </span>
      </button>
      <p v-if="talkDisabledReason" id="talk-disabled-reason" class="control-panel__talk-hint">
        {{ talkDisabledText }}
      </p>
      <p
        v-else-if="talkErrorText"
        class="control-panel__talk-hint control-panel__talk-hint--error"
        role="status"
        aria-live="polite"
      >
        {{ talkErrorText }}
      </p>
      <p v-else class="control-panel__talk-hint" aria-live="polite">
        {{ talkStateText }}
      </p>
    </div>

    <!-- Device Control (only for device channels) -->
    <div v-if="showDeviceControl" class="control-panel__section">
      <div class="control-panel__section-title">
        <Icon icon="ant-design:setting-outlined" :size="14" />
        {{ t('video.device.live.control.title') }}
      </div>
      <div class="control-panel__device-actions">
        <a-button
          size="small"
          block
          :type="recording ? 'primary' : 'default'"
          :danger="recording"
          :loading="deviceActionPending === 'record'"
          :disabled="!!deviceActionPending && deviceActionPending !== 'record'"
          @click="handleDeviceAction('record')"
        >
          <template v-if="deviceActionPending !== 'record'" #icon
            ><Icon icon="ant-design:video-camera-add-outlined" :size="12"
          /></template>
          {{
            recording
              ? t('video.device.live.control.recordStop')
              : t('video.device.live.control.recordStart')
          }}
        </a-button>
        <a-button
          size="small"
          block
          :type="guarded ? 'primary' : 'default'"
          :loading="deviceActionPending === 'guard'"
          :disabled="!!deviceActionPending && deviceActionPending !== 'guard'"
          @click="handleDeviceAction('guard')"
        >
          <template v-if="deviceActionPending !== 'guard'" #icon
            ><Icon icon="ant-design:safety-certificate-outlined" :size="12"
          /></template>
          {{
            guarded
              ? t('video.device.live.control.guardReset')
              : t('video.device.live.control.guardSet')
          }}
        </a-button>
        <a-button
          size="small"
          block
          :loading="deviceActionPending === 'keyframe'"
          :disabled="!!deviceActionPending && deviceActionPending !== 'keyframe'"
          @click="handleDeviceAction('keyframe')"
        >
          <template v-if="deviceActionPending !== 'keyframe'" #icon
            ><Icon icon="ant-design:pic-center-outlined" :size="12"
          /></template>
          {{ t('video.device.live.control.forceKeyFrame') }}
        </a-button>
        <a-button
          size="small"
          block
          :loading="deviceActionPending === 'syncCatalog'"
          :disabled="!!deviceActionPending && deviceActionPending !== 'syncCatalog'"
          @click="handleDeviceAction('syncCatalog')"
        >
          <template v-if="deviceActionPending !== 'syncCatalog'" #icon
            ><Icon icon="ant-design:sync-outlined" :size="12"
          /></template>
          {{ t('video.device.live.syncCatalog') }}
        </a-button>
        <a-popconfirm
          :title="t('video.device.live.control.teleBootConfirm')"
          :ok-text="t('common.okText')"
          :cancel-text="t('common.cancelText')"
          @confirm="handleDeviceAction('teleBoot')"
        >
          <a-button
            size="small"
            block
            danger
            :loading="deviceActionPending === 'teleBoot'"
            :disabled="!!deviceActionPending && deviceActionPending !== 'teleBoot'"
          >
            <template v-if="deviceActionPending !== 'teleBoot'" #icon
              ><Icon icon="ant-design:poweroff-outlined" :size="12"
            /></template>
            {{ t('video.device.live.control.teleBoot') }}
          </a-button>
        </a-popconfirm>
      </div>
    </div>

    <!-- Stream URLs -->
    <div v-if="activeSource && streamInfo" class="control-panel__section">
      <div class="control-panel__section-title">
        <Icon icon="ant-design:link-outlined" :size="14" />
        {{ t('video.device.live.streamUrls') }}
      </div>
      <div class="control-panel__urls">
        <template v-for="(urlObj, protocol) in streamUrlMap" :key="protocol">
          <div v-if="urlObj" class="control-panel__url-item">
            <span class="control-panel__url-label">{{ protocol }}</span>
            <a-typography-paragraph
              :copyable="{ text: urlObj }"
              :ellipsis="{ rows: 1 }"
              :content="urlObj"
              class="control-panel__url-value"
            />
          </div>
        </template>
      </div>
    </div>

    <!-- Quick Actions -->
    <div v-if="activeSource" class="control-panel__section">
      <div class="control-panel__section-title">
        <Icon icon="ant-design:thunderbolt-outlined" :size="14" />
        {{ t('video.device.live.control.quickActions') }}
      </div>
      <div class="control-panel__actions">
        <a-button size="small" @click="$emit('snapshot')">
          <template #icon><Icon icon="ant-design:camera-outlined" :size="14" /></template>
          {{ t('video.device.live.snapshot') }}
        </a-button>
        <a-button size="small" @click="$emit('fullscreen')">
          <template #icon><Icon icon="ant-design:fullscreen-outlined" :size="14" /></template>
          {{ t('video.device.live.fullscreen') }}
        </a-button>
        <a-button size="small" danger @click="$emit('close-cell')">
          <template #icon><Icon icon="ant-design:close-outlined" :size="14" /></template>
          {{ t('video.device.live.stop') }}
        </a-button>
      </div>
    </div>
  </div>
</template>

<script lang="ts">
  import {
    computed,
    defineComponent,
    onBeforeUnmount,
    onMounted,
    ref,
    watch,
    type PropType,
  } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { Icon } from '/@/components/Icon';
  import { ptzControl } from '/@/api/video/device/ptz';
  import { syncCatalog } from '/@/api/video/device/info';
  import {
    teleBoot,
    recordStart,
    recordStop,
    guardSet,
    guardReset,
    forceKeyFrame,
  } from '/@/api/video/device/deviceControl';
  import type { StreamSource } from '../types';
  import type {
    TalkAudioInput,
    TalkDisabledReason,
    TalkState,
    TalkUserError,
  } from '../hooks/useTalk';

  export default defineComponent({
    name: 'ControlPanel',
    components: { Icon },
    props: {
      activeSource: { type: Object as PropType<StreamSource | null>, default: null },
      playerType: { type: String, default: 'jessibuca' },
      streamInfo: { type: Object, default: null },
      cellStatus: { type: String, default: 'empty' },
      mediaReady: { type: Boolean, default: false },
      webrtcDisabled: { type: Boolean, default: true },
      talkState: { type: String as PropType<TalkState>, default: 'idle' },
      talkElapsed: { type: Number, default: 0 },
      talkDisabledReason: {
        type: String as PropType<TalkDisabledReason | null>,
        default: null,
      },
      talkError: { type: Object as PropType<TalkUserError | null>, default: null },
      audioInputs: { type: Array as PropType<TalkAudioInput[]>, default: () => [] },
      selectedAudioInputId: { type: String, default: '' },
    },
    emits: [
      'update:playerType',
      'snapshot',
      'fullscreen',
      'close-cell',
      'talk-start',
      'talk-stop',
      'select-audio-input',
    ],
    setup(props, { emit }) {
      const { t } = useI18n();
      const { createMessage } = useMessage();
      const ptzSpeed = ref(128);
      const holdActive = ref(false);
      let holdOrigin: 'pointer' | 'keyboard' | null = null;
      let activePointerId: number | null = null;
      let activePointerTarget: HTMLElement | null = null;

      const sourceIcon = computed(() => {
        switch (props.activeSource?.sourceType) {
          case 'channel':
            return 'ant-design:video-camera-outlined';
          case 'proxy':
            return 'ant-design:cloud-download-outlined';
          case 'push':
            return 'ant-design:cloud-upload-outlined';
          default:
            return 'ant-design:video-camera-outlined';
        }
      });

      const sourceName = computed(() => {
        if (!props.activeSource) return '';
        switch (props.activeSource.sourceType) {
          case 'channel':
            return props.activeSource.channelName || props.activeSource.channelIdentification || '';
          case 'proxy':
            return props.activeSource.proxyName || props.activeSource.streamIdentification || '';
          case 'push':
            return props.activeSource.streamIdentification || props.activeSource.appId || '';
          default:
            return '';
        }
      });

      const sourceTypeLabel = computed(() => {
        switch (props.activeSource?.sourceType) {
          case 'channel':
            return `${props.activeSource.accessProtocol || 'CHANNEL'} · ${
              props.activeSource.deviceIdentification || ''
            }`;
          case 'proxy':
            return t('video.device.live.source.proxy');
          case 'push':
            return t('video.device.live.source.push');
          default:
            return '';
        }
      });

      const showPtz = computed(() => {
        return (
          props.activeSource?.sourceType === 'channel' &&
          props.activeSource?.ptzCapability &&
          props.activeSource?.deviceIdentification &&
          props.activeSource?.channelIdentification
        );
      });

      const showDeviceControl = computed(() => {
        return (
          props.activeSource?.sourceType === 'channel' &&
          props.activeSource?.deviceIdentification &&
          props.activeSource?.channelIdentification
        );
      });

      const talkControlDisabled = computed(
        () => !props.activeSource || props.talkDisabledReason !== null,
      );

      const microphoneOptions = computed(() =>
        props.audioInputs.map((input, index) => ({
          label: input.label || `${t('video.device.live.talk.microphoneFallback')} ${index + 1}`,
          value: input.deviceId,
        })),
      );

      const disabledMessageKeys: Record<TalkDisabledReason, string> = {
        'unsupported-channel': 'video.device.live.talk.disabled.unsupportedChannel',
        'protocol-no-talk': 'video.device.live.talk.disabled.protocolNoTalk',
        'preview-not-playing': 'video.device.live.talk.disabled.previewNotPlaying',
        'media-not-ready': 'video.device.live.talk.disabled.mediaNotReady',
      };

      const errorMessageKeys: Record<TalkUserError['reason'], string> = {
        'microphone-denied': 'video.device.live.talk.error.microphoneDenied',
        'microphone-unavailable': 'video.device.live.talk.error.microphoneUnavailable',
        'device-no-answer': 'video.device.live.talk.error.deviceNoAnswer',
        'device-rejected': 'video.device.live.talk.error.deviceRejected',
        'capability-unavailable': 'video.device.live.talk.error.capabilityUnavailable',
        'session-conflict': 'video.device.live.talk.error.sessionConflict',
        'media-unavailable': 'video.device.live.talk.error.mediaUnavailable',
        'preview-required': 'video.device.live.talk.error.previewRequired',
        'publish-token-expired': 'video.device.live.talk.error.publishTokenExpired',
        'publish-failed': 'video.device.live.talk.error.publishFailed',
        'request-failed': 'video.device.live.talk.error.requestFailed',
      };

      const talkDisabledText = computed(() =>
        props.talkDisabledReason ? t(disabledMessageKeys[props.talkDisabledReason]) : '',
      );

      const talkErrorText = computed(() =>
        props.talkError ? t(errorMessageKeys[props.talkError.reason]) : '',
      );

      const talkButtonLabel = computed(() => {
        switch (props.talkState) {
          case 'requesting':
            return t('video.device.live.talk.connecting');
          case 'talking':
            return t('video.device.live.talk.talking');
          case 'noAnswer':
            return t('video.device.live.talk.noAnswer');
          case 'failed':
            return t('video.device.live.talk.failed');
          default:
            return t('video.device.live.talk.holdToTalk');
        }
      });

      const talkStateText = computed(() => {
        if (props.talkState === 'requesting') return t('video.device.live.talk.connectingHint');
        if (props.talkState === 'talking') return t('video.device.live.talk.talkingHint');
        return t('video.device.live.talk.idleHint');
      });

      const formattedTalkElapsed = computed(() => {
        const elapsed = Math.max(0, Math.floor(props.talkElapsed));
        const minutes = String(Math.floor(elapsed / 60)).padStart(2, '0');
        const seconds = String(elapsed % 60).padStart(2, '0');
        return `${minutes}:${seconds}`;
      });

      const streamUrlMap = computed(() => {
        const info = props.streamInfo;
        if (!info) return {};
        const map: Record<string, string> = {};
        if (info.flv?.url) map['HTTP-FLV'] = info.flv.url;
        if (info.wsFlv?.url) map['WS-FLV'] = info.wsFlv.url;
        if (info.hls?.url) map['HLS'] = info.hls.url;
        if (info.rtmp?.url) map['RTMP'] = info.rtmp.url;
        if (info.rtsp?.url) map['RTSP'] = info.rtsp.url;
        if (info.rtc?.url) map['WebRTC'] = info.rtc.url;
        if (info.fmp4?.url) map['FMP4'] = info.fmp4.url;
        // For proxy/push zlmMediaServerStreamInfoList
        if (info.zlmMediaServerStreamInfoList?.length) {
          const first = info.zlmMediaServerStreamInfoList[0];
          if (first.flv) map['HTTP-FLV'] = first.flv;
          if (first.wsFlv) map['WS-FLV'] = first.wsFlv;
          if (first.hls) map['HLS'] = first.hls;
          if (first.rtmp) map['RTMP'] = first.rtmp;
          if (first.rtsp) map['RTSP'] = first.rtsp;
        }
        return map;
      });

      /** PTZ direction map */
      /**
       * 界面上的按键名 → 后端的方向枚举（PtzDirectionEnum）。
       *
       * <p>后端的契约是「command 说做什么、direction 说往哪转」：方向类操作一律
       * command=DIRECTION，具体方向放 direction；变倍是 command=ZOOM，
       * 方向放 zoomDirection（1 缩小 / 2 放大，对应 SipUtils 的 inOut 编码）。
       *
       * <p>此前这里把方向名直接当成 command 发（如 command="up"），后端在
       * PtzCommandEnum 里找不到就抛「不支持的PTZ命令」——请求发得出去、
       * 却永远走不到 SIP 那一层。
       */
      const ptzDirectionMap: Record<string, string> = {
        up: 'UP',
        down: 'DOWN',
        left: 'LEFT',
        right: 'RIGHT',
        up_left: 'LEFT_UP',
        up_right: 'RIGHT_UP',
        down_left: 'LEFT_DOWN',
        down_right: 'RIGHT_DOWN',
        stop: 'STOP',
      };

      /** 变倍方向：与后端 SipUtils.cmdString 的 inOut 编码一致。 */
      const ZOOM_IN = 2;
      const ZOOM_OUT = 1;

      async function handlePtz(action: string) {
        const deviceIdentification = props.activeSource?.deviceIdentification;
        const channelIdentification = props.activeSource?.channelIdentification;
        if (!deviceIdentification || !channelIdentification) return;

        try {
          if (action === 'zoom_in' || action === 'zoom_out') {
            await ptzControl({
              deviceIdentification,
              channelIdentification,
              command: 'ZOOM',
              zoomDirection: action === 'zoom_in' ? ZOOM_IN : ZOOM_OUT,
              zoomSpeed: ptzSpeed.value,
            });
            return;
          }

          const mapped = ptzDirectionMap[action];
          if (!mapped) {
            console.warn('PTZ: 未知的操作', action);
            return;
          }
          // 停止是独立命令，不是一个"方向"——发 DIRECTION+STOP 后端同样识别，
          // 但用 STOP 命令语义更直接，也和松开按键的行为一致。
          await ptzControl({
            deviceIdentification,
            channelIdentification,
            command: mapped === 'STOP' ? 'STOP' : 'DIRECTION',
            direction: mapped,
            moveSpeed: ptzSpeed.value,
          });
        } catch (e: any) {
          console.warn('PTZ control error:', e);
        }
      }

      /**
       * 设备控制的执行态。
       *
       * <p>录像与布防是开关而不是一次性动作,按钮文案要跟着状态走,否则用户无从判断
       * 当前是否正在录像。GB28181 的控制是异步的(平台发 MESSAGE、设备回 200 OK),
       * 应答只代表"设备收到了",这里据此翻转本地状态;切换通道时必须清空 ——
       * 这些状态属于某一路通道,带到下一路上就是错的。
       */
      const recording = ref(false);
      const guarded = ref(false);
      const deviceActionPending = ref<string | null>(null);

      watch(
        () => props.activeSource?.channelIdentification,
        () => {
          recording.value = false;
          guarded.value = false;
          deviceActionPending.value = null;
        },
      );

      async function handleDeviceAction(action: string) {
        const deviceIdentification = props.activeSource?.deviceIdentification;
        const channelIdentification = props.activeSource?.channelIdentification;
        if (!deviceIdentification || !channelIdentification) return;
        // 同一个动作重复点击直接忽略:设备侧控制是异步的,连点会发出多条互相矛盾的指令。
        if (deviceActionPending.value) return;

        deviceActionPending.value = action;
        try {
          if (action === 'record') {
            const next = !recording.value;
            await (next ? recordStart : recordStop)(deviceIdentification, channelIdentification);
            recording.value = next;
            createMessage.success(
              t(
                next
                  ? 'video.device.live.control.recordStartSuccess'
                  : 'video.device.live.control.recordStopSuccess',
              ),
            );
          } else if (action === 'guard') {
            const next = !guarded.value;
            await (next ? guardSet : guardReset)(deviceIdentification, channelIdentification);
            guarded.value = next;
            createMessage.success(
              t(
                next
                  ? 'video.device.live.control.guardSetSuccess'
                  : 'video.device.live.control.guardResetSuccess',
              ),
            );
          } else if (action === 'keyframe') {
            await forceKeyFrame(deviceIdentification, channelIdentification);
            createMessage.success(t('video.device.live.control.forceKeyFrameSuccess'));
          } else if (action === 'teleBoot') {
            // 重启会让设备断开重连：平台据此作废旧的点播会话，前端的自动重连再把画面接回来。
            // 这是唯一会中断媒体的控制命令，因此在界面上做了二次确认。
            await teleBoot(deviceIdentification, channelIdentification);
            createMessage.success(t('video.device.live.control.teleBootSuccess'));
          } else if (action === 'syncCatalog') {
            // 目录同步是设备级操作，只需设备编号。设备侧增删通道、改云台类型这类变化
            // 平台不会主动感知，缺了这个入口就只能把设备断开等它超时离线才会重查。
            await syncCatalog(deviceIdentification);
            createMessage.success(t('video.device.live.syncCatalogSuccess'));
          }
        } catch (e: any) {
          const failedKey =
            action === 'record'
              ? 'video.device.live.control.recordFailed'
              : action === 'guard'
                ? 'video.device.live.control.guardFailed'
                : action === 'syncCatalog'
                  ? 'video.device.live.syncCatalogFailed'
                  : action === 'teleBoot'
                    ? 'video.device.live.control.teleBootFailed'
                    : 'video.device.live.control.forceKeyFrameFailed';
          createMessage.error(e?.message || t(failedKey));
        } finally {
          deviceActionPending.value = null;
        }
      }

      function beginHold(origin: 'pointer' | 'keyboard') {
        if (talkControlDisabled.value || holdActive.value) return;
        holdOrigin = origin;
        holdActive.value = true;
        emit('talk-start');
      }

      function releaseHold() {
        if (!holdActive.value) return;
        const pointerId = activePointerId;
        const pointerTarget = activePointerTarget;
        holdActive.value = false;
        holdOrigin = null;
        activePointerId = null;
        activePointerTarget = null;
        if (pointerId !== null && pointerTarget) {
          try {
            if (pointerTarget.hasPointerCapture?.(pointerId) !== false) {
              pointerTarget.releasePointerCapture?.(pointerId);
            }
          } catch (_error) {
            // The browser may already have released capture on pointerup/cancel.
          }
        }
        emit('talk-stop');
      }

      function handlePointerDown(event: PointerEvent) {
        if (event.button !== 0 || talkControlDisabled.value || holdActive.value) return;
        activePointerId = event.pointerId;
        activePointerTarget = event.currentTarget as HTMLElement | null;
        try {
          activePointerTarget?.setPointerCapture?.(event.pointerId);
        } catch (_error) {
          // Capture can fail when the element is detached; release paths remain idempotent.
        }
        beginHold('pointer');
      }

      function handlePointerRelease(event: PointerEvent) {
        if (holdOrigin !== 'pointer') return;
        if (activePointerId !== null && event.pointerId !== activePointerId) return;
        releaseHold();
      }

      function isTalkKey(event: KeyboardEvent): boolean {
        return event.key === ' ' || event.key === 'Enter';
      }

      function handleTalkKeyDown(event: KeyboardEvent) {
        if (!isTalkKey(event)) return;
        event.preventDefault();
        if (event.repeat) return;
        beginHold('keyboard');
      }

      function handleTalkKeyUp(event: KeyboardEvent) {
        if (!isTalkKey(event) || holdOrigin !== 'keyboard') return;
        event.preventDefault();
        releaseHold();
      }

      function handleMicrophoneChange(deviceId: string) {
        emit('select-audio-input', deviceId);
      }

      function releaseWhenHidden() {
        if (document.visibilityState === 'hidden') releaseHold();
      }

      function activeSourceIdentity(): string {
        const source = props.activeSource;
        if (!source) return '';
        return JSON.stringify([
          source.sourceType,
          source.deviceIdentification || '',
          source.channelIdentification || '',
          source.proxyId || '',
          source.pushId || '',
          source.id || '',
        ]);
      }

      watch(
        [() => props.mediaReady, () => props.playerType, activeSourceIdentity],
        (next, previous) => {
          if (holdActive.value && next.some((value, index) => value !== previous[index])) {
            releaseHold();
          }
        },
      );

      watch(
        () => props.talkDisabledReason,
        (reason) => {
          if (reason) releaseHold();
        },
      );

      onMounted(() => {
        window.addEventListener('blur', releaseHold);
        document.addEventListener('visibilitychange', releaseWhenHidden);
      });

      onBeforeUnmount(() => {
        window.removeEventListener('blur', releaseHold);
        document.removeEventListener('visibilitychange', releaseWhenHidden);
        releaseHold();
      });

      return {
        t,
        ptzSpeed,
        recording,
        guarded,
        deviceActionPending,
        sourceIcon,
        sourceName,
        sourceTypeLabel,
        showPtz,
        showDeviceControl,
        talkControlDisabled,
        microphoneOptions,
        talkDisabledText,
        talkErrorText,
        talkButtonLabel,
        talkStateText,
        formattedTalkElapsed,
        holdActive,
        streamUrlMap,
        handlePtz,
        handleDeviceAction,
        handlePointerDown,
        handlePointerRelease,
        handleTalkKeyDown,
        handleTalkKeyUp,
        handleMicrophoneChange,
        releaseHold,
      };
    },
  });
</script>

<style lang="less" scoped>
  @primary: #5d87ff;
  @success: #13deb9;
  @warning: #ffae1f;
  @purple: #7c5cfc;

  .control-panel {
    display: flex;
    flex-direction: column;
    height: 100%;
    background: #fff;
    border-radius: 12px;
    box-shadow: 0 2px 12px rgba(0, 0, 0, 0.04);
    overflow-y: auto;

    &::-webkit-scrollbar {
      width: 4px;
    }

    &::-webkit-scrollbar-thumb {
      background: #d4dbe4;
      border-radius: 4px;
    }

    &__empty {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 12px;
      padding: 40px 20px;
      color: #8c97a5;
      font-size: 13px;
    }

    &__header {
      display: flex;
      align-items: center;
      gap: 10px;
      padding: 14px 16px;
      border-bottom: 1px solid #f0f2f5;

      &-icon {
        width: 36px;
        height: 36px;
        border-radius: 10px;
        display: flex;
        align-items: center;
        justify-content: center;
        color: #fff;
        flex-shrink: 0;

        &--channel {
          background: linear-gradient(135deg, @primary, fade(@primary, 70%));
        }

        &--proxy {
          background: linear-gradient(135deg, @purple, fade(@purple, 70%));
        }

        &--push {
          background: linear-gradient(135deg, @warning, fade(@warning, 70%));
        }
      }

      &-info {
        flex: 1;
        min-width: 0;
        display: flex;
        flex-direction: column;
        gap: 2px;
      }

      &-name {
        font-size: 14px;
        font-weight: 600;
        color: #2a3547;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }

      &-type {
        font-size: 11px;
        color: #8c97a5;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
    }

    &__section {
      padding: 12px 16px;
      border-bottom: 1px solid #f6f8fb;

      &:last-child {
        border-bottom: none;
      }

      &-title {
        display: flex;
        align-items: center;
        gap: 6px;
        font-size: 13px;
        font-weight: 600;
        color: #2a3547;
        margin-bottom: 10px;
      }
    }

    &__player-switch {
      width: 100%;

      :deep(.ant-radio-button-wrapper) {
        flex: 1;
        text-align: center;
        font-size: 12px;
      }
    }

    &__player-hint,
    &__talk-hint {
      margin: 8px 0 0;
      color: #6b778c;
      font-size: 11px;
      line-height: 1.5;
    }

    &__microphone {
      width: 100%;
      margin-bottom: 8px;
    }

    &__talk-button {
      width: 100%;
      min-height: 42px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      border: 1px solid fade(@primary, 45%);
      border-radius: 6px;
      background: fade(@primary, 7%);
      color: @primary;
      font: inherit;
      font-size: 13px;
      font-weight: 600;
      cursor: pointer;
      touch-action: none;
      user-select: none;
      transition: background 0.15s ease, border-color 0.15s ease, color 0.15s ease;

      &:focus-visible {
        outline: 2px solid fade(@primary, 45%);
        outline-offset: 2px;
      }

      &:disabled {
        border-color: #d9dee7;
        background: #f5f7fa;
        color: #9aa5b5;
        cursor: not-allowed;
      }

      &--held,
      &--requesting,
      &--talking {
        border-color: @primary;
        background: @primary;
        color: #fff;
      }

      &--failed,
      &--noAnswer {
        border-color: #fa896b;
        background: fade(#fa896b, 8%);
        color: #d9583b;
      }
    }

    &__talk-elapsed {
      min-width: 38px;
      font-variant-numeric: tabular-nums;
    }

    &__talk-hint--error {
      color: #d9583b;
    }

    &__urls {
      display: flex;
      flex-direction: column;
      gap: 6px;
    }

    &__url-item {
      display: flex;
      align-items: center;
      gap: 8px;
    }

    &__url-label {
      font-size: 11px;
      font-weight: 600;
      color: @primary;
      background: fade(@primary, 10%);
      padding: 1px 6px;
      border-radius: 4px;
      flex-shrink: 0;
      min-width: 60px;
      text-align: center;
    }

    &__url-value {
      flex: 1;
      min-width: 0;
      margin-bottom: 0 !important;
      font-size: 11px;
    }

    &__ptz-grid {
      display: grid;
      grid-template-columns: repeat(3, 1fr);
      gap: 4px;
      margin-bottom: 10px;

      .ant-btn {
        display: flex;
        align-items: center;
        justify-content: center;
        height: 32px;
      }
    }

    &__ptz-zoom {
      display: flex;
      gap: 6px;
      margin-bottom: 8px;

      .ant-btn {
        font-size: 12px;
        display: flex;
        align-items: center;
        justify-content: center;
        gap: 4px;
      }
    }

    &__ptz-speed {
      display: flex;
      align-items: center;
      gap: 8px;
      font-size: 12px;
      color: #5a6a85;

      .ant-slider {
        flex: 1;
      }
    }

    &__device-actions {
      display: flex;
      flex-direction: column;
      gap: 6px;

      .ant-btn {
        font-size: 12px;
        text-align: left;
      }
    }

    &__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;

      .ant-btn {
        font-size: 12px;
      }
    }
  }
</style>
