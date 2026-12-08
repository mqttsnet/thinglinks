<template>
  <PageWrapper dense contentFullHeight contentClass="playback-page">
    <div class="playback-layout">
      <!-- Left Panel -->
      <div class="playback-left">
        <Card :bordered="false" class="left-card">
          <!-- Date Picker -->
          <div class="left-section">
            <div class="section-label">
              <CalendarOutlined />
              {{ t('video.record.playback.selectDate') }}
            </div>
            <a-date-picker
              v-model:value="selectedDate"
              :allow-clear="false"
              style="width: 100%"
              size="small"
              @change="handleDateChange"
            />
          </div>

          <!-- Playback Type -->
          <div class="left-section">
            <div class="section-label">
              <SwitcherOutlined />
              {{ t('video.record.playback.sourceType') }}
            </div>
            <a-radio-group
              v-model:value="playbackType"
              size="small"
              button-style="solid"
              class="type-radio"
              @change="handlePlaybackTypeChange"
            >
              <a-tooltip
                :title="
                  deviceModeAvailable ? '' : t('video.record.playback.deviceRecordUnsupported')
                "
              >
                <a-radio-button value="device" :disabled="!deviceModeAvailable">{{
                  t('video.record.playback.deviceRecord')
                }}</a-radio-button>
              </a-tooltip>
              <a-radio-button value="cloud">{{
                t('video.record.playback.cloudRecord')
              }}</a-radio-button>
            </a-radio-group>
          </div>

          <!-- 取流倍速（仅设备模式且该设备支持从设备起播时可选） -->
          <div
            class="left-section"
            v-if="playbackType === 'device' && devicePlaybackSupported"
          >
            <div class="section-label">
              <PlaySquareOutlined />
              {{ t('video.record.playback.deviceFetchSpeed') }}
            </div>
            <a-select
              :value="deviceFetchSpeed"
              :options="deviceFetchSpeedOptions"
              size="small"
              style="width: 100%"
              @change="handleDeviceFetchSpeedChange"
            />
            <div v-if="deviceFetchSpeed > 1" class="device-fetch-hint">
              {{ t('video.record.playback.deviceFastHint') }}
            </div>
          </div>

          <!-- Channel Selector -->
          <div class="left-section channel-section">
            <div class="section-label">
              <VideoCameraOutlined />
              {{ t('video.record.playback.channelList') }}
            </div>
            <ChannelSelector ref="channelSelectorRef" @select="handleChannelSelect" />
          </div>

          <!-- Device Recording Segments (Device mode) -->
          <div
            class="left-section file-section"
            v-if="playbackType === 'device' && deviceRecordSearchSupported"
          >
            <div class="section-label">
              <ProfileOutlined />
              {{ t('video.record.playback.deviceRecordSegments') }}
            </div>
            <a-alert
              v-if="!devicePlaybackSupported"
              type="info"
              show-icon
              :message="t('video.record.playback.deviceRecordListOnly')"
              class="device-record-alert"
            />
            <a-spin :spinning="deviceRecordsLoading">
              <a-empty
                v-if="!deviceRecordsLoading && !deviceRecords.length"
                :image="SimpleEmptyImage"
                :description="t('video.record.playback.deviceRecordEmpty')"
              />
              <ul v-else class="device-record-list">
                <li
                  v-for="record in deviceRecords"
                  :key="record.recordIdentification || record.startTime"
                >
                  <div class="device-record-time">
                    {{ formatClock(record.startTime) }} - {{ formatClock(record.endTime) }}
                  </div>
                  <div class="device-record-name" v-if="record.name">{{ record.name }}</div>
                </li>
              </ul>
            </a-spin>
          </div>

          <!-- Record File List (Cloud mode) -->
          <div class="left-section file-section" v-if="playbackType === 'cloud'">
            <RecordFileList
              :files="recordFiles"
              :active-file-id="activeFileId"
              :loading="filesLoading"
              @select="handleFileSelect"
              @download="handleFileDownload"
            />
          </div>
        </Card>
      </div>

      <!-- Right Panel -->
      <div class="playback-right">
        <!-- Player Card -->
        <Card :bordered="false" class="player-card">
          <template #title>
            <div class="player-header">
              <div class="player-title">
                <PlaySquareOutlined />
                <span>{{ t('video.record.playback.videoPlayback') }}</span>
                <Tag v-if="playbackStatus === 'playing'" color="success">
                  {{ t('video.record.playback.playing') }}
                </Tag>
                <Tag v-else-if="playbackStatus === 'paused'" color="warning">
                  {{ t('video.record.playback.paused') }}
                </Tag>
                <Tag v-else-if="playbackStatus === 'loading'" color="processing">
                  {{ t('video.record.playback.loading') }}
                </Tag>
              </div>
              <div class="player-type-selector">
                <a-select
                  :value="currentPlayerType"
                  :options="playerTypeOptions"
                  size="small"
                  style="width: 130px"
                  @change="handlePlayerTypeChange"
                />
              </div>
            </div>
          </template>

          <!-- Player Area -->
          <div class="player-area">
            <div v-if="!videoUrl" class="player-placeholder">
              <div class="placeholder-icon">
                <VideoCameraOutlined />
              </div>
              <div class="placeholder-text">
                {{
                  playUrlError ||
                  (selectedChannel
                    ? t('video.record.playback.clickToPlay')
                    : t('video.record.playback.selectChannelFirst'))
                }}
              </div>
              <div class="placeholder-hint">
                {{ t('video.record.playback.shortcutHint') }}
              </div>
            </div>
            <VideoPlayer
              v-else-if="activePlayerEventBridge"
              :key="activePlayerEventBridge.token.id"
              ref="playerRef"
              :url="videoUrl"
              :playerType="currentPlayerType"
              :height="playerHeight"
              auto-aspect
              @play="activePlayerEventBridge.onPlay"
              @pause="activePlayerEventBridge.onPause"
              @error="activePlayerEventBridge.onError"
            />
          </div>
        </Card>

        <!-- Timeline Card -->
        <Card :bordered="false" class="timeline-card" v-if="selectedChannel">
          <RecordTimeline
            ref="timelineRef"
            :segments="timelineSegments"
            :currentTime="currentPlayTime"
            @seek="handleTimelineSeek"
          />
        </Card>

        <!-- Controls Card -->
        <Card :bordered="false" class="controls-card" v-if="selectedChannel">
          <PlaybackControls
            :playing="playbackStatus === 'playing'"
            :currentSpeed="currentSpeed"
            :currentTime="currentPlayTime"
            :canControl="!!videoUrl"
            :canDownload="playbackType === 'cloud' && !!activeFileId"
            @play="handlePlay"
            @pause="handlePause"
            @stop="handleStop"
            @seek-forward="handleSeekForward"
            @seek-backward="handleSeekBackward"
            @speed-change="handleSpeedChange"
            @screenshot="handleScreenshot"
            @download="handleDownloadCurrent"
            @fullscreen="handleFullscreen"
          />
        </Card>
      </div>
    </div>
  </PageWrapper>
</template>

<script lang="ts" setup>
  import { ref, computed, watch, onMounted, onUnmounted } from 'vue';
  import dayjs, { Dayjs } from 'dayjs';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { PageWrapper } from '/@/components/Page';
  import { Card, Empty, Tag } from 'ant-design-vue';
  import {
    CalendarOutlined,
    SwitcherOutlined,
    VideoCameraOutlined,
    PlaySquareOutlined,
    ProfileOutlined,
  } from '@ant-design/icons-vue';
  import { VideoPlayer } from '/@/components/video/player';
  import { PlayUrlResolutionError } from '/@/components/video/player/resolvePlayUrl';
  import { VideoPlayerType } from '/@/enums/video/player';
  import type { PlayerType, ResolvablePlayerType } from '/@/components/video/player';
  import type { PageProtocol } from '/@/components/video/player/resolvePlayUrl';
  import type { VideoDeviceChannelResultVO } from '/@/api/video/device/model/channelModel';
  import type { VideoRecordFileResultVO } from '/@/api/video/record/model/fileModel';
  import type {
    PlaybackResultVO,
    DeviceRecordResultVO,
  } from '/@/api/video/record/model/playbackModel';

  import { capability as fetchDeviceCapability } from '/@/api/video/device/info';
  import { listByDate } from '/@/api/video/record/file';
  import { getPlayUrl as getFilePlayUrl, getDownloadUrl } from '/@/api/video/record/file';
  import {
    playbackStart,
    playbackStop,
    playbackPause,
    playbackResume,
    playbackSpeed,
    playbackSeek,
    deviceRecordList,
  } from '/@/api/video/stream/playback';
  import { downloadStart, downloadStop } from '/@/api/video/stream/download';

  import ChannelSelector from './components/ChannelSelector.vue';
  import RecordFileList from './components/RecordFileList.vue';
  import RecordTimeline from './components/RecordTimeline.vue';
  import PlaybackControls from './components/PlaybackControls.vue';
  import {
    destroyPlaybackPlayer,
    getPlaybackPlayerTypeForMode,
    getPlaybackPlayerTypes,
    resolveDevicePlaybackSelection,
    resolveDevicePlaybackUrl,
    toPlaybackSeekOffset,
  } from './playbackPlayer';
  import type { PlaybackMode } from './playbackPlayer';
  import { enqueuePlaybackTupleOperation } from './playbackSessionCoordinator';
  import type { PlaybackTupleOwner } from './playbackSessionCoordinator';

  const { t } = useI18n();
  const { createMessage } = useMessage();

  // ─── State ──────────────────────────────
  const selectedDate = ref<Dayjs>(dayjs());
  const SimpleEmptyImage = Empty.PRESENTED_IMAGE_SIMPLE;

  /**
   * 只显示时分秒。设备录像时段都落在所选日期内，重复的年月日是噪音。
   */
  function formatClock(value?: string) {
    if (!value) return '--:--:--';
    const parsed = dayjs(value);
    return parsed.isValid() ? parsed.format('HH:mm:ss') : value;
  }

  const playbackType = ref<'device' | 'cloud'>('cloud');
  /**
   * 用户主动选的回放类型，与当前生效的 playbackType 分开记。
   * 切到不支持设备录像的通道时 playbackType 会被压回云端，
   * 只记一个值的话，等切回支持的通道，用户的选择就再也回不来了。
   */
  const preferredPlaybackType = ref<'device' | 'cloud'>('cloud');

  function handlePlaybackTypeChange() {
    preferredPlaybackType.value = playbackType.value;
  }
  // 平台对该设备接入协议实现到什么程度。未查到时按「不支持」处理：
  // 宁可少给一个入口，也不给一个按下去必然报错的按钮。
  const devicePlaybackSupported = ref(false);
  const deviceRecordSearchSupported = ref(false);
  const deviceRecords = ref<DeviceRecordResultVO[]>([]);
  const deviceRecordsLoading = ref(false);
  /** 能列出录像也算可用——ONVIF 只能列不能播，入口照给，但要说清楚。 */
  const deviceModeAvailable = computed(
    () => devicePlaybackSupported.value || deviceRecordSearchSupported.value,
  );
  const selectedChannel = ref<VideoDeviceChannelResultVO | null>(null);
  const recordFiles = ref<VideoRecordFileResultVO[]>([]);
  const filesLoading = ref(false);
  const activeFileId = ref<string>('');
  const videoUrl = ref('');
  const playUrlError = ref('');
  const playbackStatus = ref<'idle' | 'loading' | 'playing' | 'paused' | 'stopped'>('idle');
  const currentSpeed = ref(1);
  /**
   * 设备侧取流倍速。1 表示标准回放（PLAYBACK 会话），大于 1 走倍速回看（DOWNLOAD 会话）。
   * 改这个值等于换一种会话，必须整段重起，不能像 currentSpeed 那样在会话内调速。
   */
  const deviceFetchSpeed = ref(1);
  const DEVICE_FETCH_SPEEDS = [1, 2, 4, 8] as const;
  const deviceFetchSpeedOptions = computed(() =>
    DEVICE_FETCH_SPEEDS.map((v) => ({
      value: v,
      label:
        v === 1
          ? t('video.record.playback.deviceFetchNormal')
          : t('video.record.playback.deviceFetchFast', { n: v }),
    })),
  );
  const deviceSessionKind = computed<DeviceSessionKind>(() =>
    deviceFetchSpeed.value > 1 ? 'download' : 'playback',
  );
  const currentPlayTime = ref(0); // seconds from 00:00
  const playerHeight = ref(420);

  // Player refs
  const playerRef = ref<any>(null);
  const timelineRef = ref<any>(null);
  const channelSelectorRef = ref<any>(null);

  // Player type
  const PLAYER_TYPE_KEY = 'video_playback_player_type';
  const savedType = readPlaybackPlayerType() || VideoPlayerType.JESSIBUCA;
  const pageProtocol = window.location.protocol as PageProtocol;
  const cloudPlayerTypes = getPlaybackPlayerTypes('cloud', null, pageProtocol);
  const currentPlayerType = ref<PlayerType>(
    cloudPlayerTypes.includes(savedType) ? savedType : VideoPlayerType.JESSIBUCA,
  );

  // Device playback state
  const devicePlaybackResult = ref<PlaybackResultVO | null>(null);
  const devicePlaybackStartSeconds = ref(0);
  let playTimeTimer: ReturnType<typeof setInterval> | null = null;

  /**
   * 设备侧会话类型。国标把「标准回放」和「倍速回看」做成两种 INVITE 会话
   * （InviteSessionTypeEnum 的 PLAYBACK / DOWNLOAD），起播与停止走不同端点，
   * 所以类型必须跟着会话走完整个生命周期——挂在不可变的 owner 上，
   * 清理时才不会拿错端点去停一个别的会话。
   *
   * 注意 playbackSessionCoordinator 的 tupleKey 只取 device/channel 两个字段，
   * 加了 kind 也不会把同一路的两种会话拆成两条队列——后端是同一个会话槽，
   * 必须继续串行。
   */
  type DeviceSessionKind = 'playback' | 'download';
  type DevicePlaybackOwner = PlaybackTupleOwner & { readonly kind: DeviceSessionKind };

  interface PlaybackLoadSnapshot {
    readonly generation: number;
    readonly mode: PlaybackMode;
    readonly owner: DevicePlaybackOwner;
    readonly date: string;
  }

  let playbackLoadGeneration = 0;
  let activeDevicePlaybackOwner: DevicePlaybackOwner | null = null;
  let cloudFileRequestGeneration = 0;
  let transportControlGeneration = 0;
  let seekControlGeneration = 0;
  let speedControlGeneration = 0;

  interface PlaybackPlayerToken {
    readonly id: number;
    readonly mode: PlaybackMode;
    readonly owner: DevicePlaybackOwner | null;
    readonly playerType: PlayerType;
    readonly url: string;
  }

  interface PlaybackPlayerEventBridge {
    readonly token: PlaybackPlayerToken;
    readonly onPlay: () => void;
    readonly onPause: () => void;
    readonly onError: (error?: unknown) => void;
  }

  let playbackPlayerTokenSequence = 0;
  const activePlayerEventBridge = ref<PlaybackPlayerEventBridge | null>(null);

  const playerTypeLabels: Record<PlayerType, string> = {
    [VideoPlayerType.JESSIBUCA]: 'Jessibuca',
    [VideoPlayerType.FLV]: 'FLV.js',
    [VideoPlayerType.HLS]: 'HLS.js',
    [VideoPlayerType.WEBRTC]: 'WebRTC',
    [VideoPlayerType.NATIVE]: 'Native',
  };

  const playerTypeOptions = computed(() =>
    getPlaybackPlayerTypes(playbackType.value, devicePlaybackResult.value, pageProtocol).map(
      (value) => ({ value, label: playerTypeLabels[value] }),
    ),
  );

  // ─── Timeline segments (computed from recordFiles or device record query) ──
  const timelineSegments = computed(() => {
    return recordFiles.value
      .filter((f) => f.startTime && f.endTime)
      .map((f) => ({
        startTime: timeToSeconds(f.startTime!),
        endTime: timeToSeconds(f.endTime!),
      }));
  });

  // ─── Helpers ──────────────────────────────
  function timeToSeconds(timeStr: string): number {
    try {
      const d = dayjs(timeStr);
      return d.hour() * 3600 + d.minute() * 60 + d.second();
    } catch {
      return 0;
    }
  }

  function setPlayUrlError() {
    const message = t('video.player.missingUrl');
    playUrlError.value = message;
    playbackStatus.value = 'stopped';
    createMessage.error(message);
  }

  function readPlaybackPlayerType(): PlayerType | undefined {
    try {
      return (localStorage.getItem(PLAYER_TYPE_KEY) as PlayerType | null) || undefined;
    } catch {
      return undefined;
    }
  }

  function persistPlaybackPlayerType(type: PlayerType) {
    try {
      localStorage.setItem(PLAYER_TYPE_KEY, type);
    } catch {
      // Playback and exact backend cleanup must not depend on browser storage availability.
    }
  }

  function createDevicePlaybackOwner(
    channel: VideoDeviceChannelResultVO,
    kind: DeviceSessionKind = 'playback',
  ): DevicePlaybackOwner | null {
    const { deviceIdentification, channelIdentification } = channel;
    if (!deviceIdentification || !channelIdentification) return null;

    return Object.freeze({ deviceIdentification, channelIdentification, kind });
  }

  function isSameDevicePlaybackTuple(
    left: DevicePlaybackOwner | null,
    right: DevicePlaybackOwner | null,
  ): boolean {
    return (
      left !== null &&
      right !== null &&
      left.deviceIdentification === right.deviceIdentification &&
      left.channelIdentification === right.channelIdentification
    );
  }

  function invalidatePlaybackLoads(): number {
    playbackLoadGeneration += 1;
    filesLoading.value = false;
    return playbackLoadGeneration;
  }

  function isCurrentLoad(snapshot: PlaybackLoadSnapshot): boolean {
    const owner = selectedChannel.value && createDevicePlaybackOwner(selectedChannel.value);
    if (!owner) return false;
    return (
      snapshot.generation === playbackLoadGeneration &&
      snapshot.mode === playbackType.value &&
      snapshot.date === selectedDate.value.format('YYYY-MM-DD') &&
      owner.deviceIdentification === snapshot.owner.deviceIdentification &&
      owner.channelIdentification === snapshot.owner.channelIdentification
    );
  }

  /**
   * 倍速回看用的是国标 DOWNLOAD 会话，设备按固定倍速整段推流，
   * 不接受暂停/续播/定位/调速——这些指令属于 PLAYBACK 会话。
   * 与其让用户按下去等一个后端错误，不如当场说清楚。停止不受此限制。
   */
  function rejectDeviceTransport(owner: DevicePlaybackOwner): boolean {
    if (owner.kind !== 'download') return false;
    createMessage.info(t('video.record.playback.deviceFastNoTransport'));
    return true;
  }

  async function stopDevicePlaybackOwner(owner: DevicePlaybackOwner): Promise<void> {
    try {
      // 用哪个端点停，取决于当初是怎么起的——两种会话在后端是分开登记的
      const stop = owner.kind === 'download' ? downloadStop : playbackStop;
      await stop(owner.deviceIdentification, owner.channelIdentification);
    } catch {
      // The backend session has its own timeout cleanup; local state must still be reset.
    }
  }

  function enqueueDevicePlaybackControl<T>(
    owner: DevicePlaybackOwner,
    operation: () => Promise<T>,
  ): Promise<T> {
    return enqueuePlaybackTupleOperation(owner, operation);
  }

  function isActiveDevicePlayback(owner: DevicePlaybackOwner): boolean {
    return (
      playbackType.value === 'device' &&
      activeDevicePlaybackOwner === owner &&
      devicePlaybackResult.value !== null
    );
  }

  function invalidatePlaybackControls() {
    transportControlGeneration += 1;
    seekControlGeneration += 1;
    speedControlGeneration += 1;
  }

  function isCurrentPlayerToken(token: PlaybackPlayerToken): boolean {
    return (
      activePlayerEventBridge.value?.token === token &&
      playbackType.value === token.mode &&
      currentPlayerType.value === token.playerType &&
      videoUrl.value === token.url &&
      (token.owner === null || activeDevicePlaybackOwner === token.owner)
    );
  }

  function acceptPlaybackPlayer(
    url: string,
    playerType: PlayerType,
    mode: PlaybackMode,
    owner: DevicePlaybackOwner | null,
  ) {
    const token: PlaybackPlayerToken = Object.freeze({
      id: ++playbackPlayerTokenSequence,
      mode,
      owner,
      playerType,
      url,
    });
    const bridge: PlaybackPlayerEventBridge = Object.freeze({
      token,
      onPlay: () => onPlayerPlay(token),
      onPause: () => onPlayerPause(token),
      onError: (error?: unknown) => {
        void onPlayerError(token, error);
      },
    });

    currentPlayerType.value = playerType;
    videoUrl.value = url;
    playUrlError.value = '';
    activePlayerEventBridge.value = bridge;
  }

  // ─── Date & Channel Selection ──────────────
  async function handleDateChange() {
    const transitionGeneration = invalidatePlaybackLoads();
    recordFiles.value = [];
    await stopPlayback({ invalidateLoads: false });
    if (transitionGeneration !== playbackLoadGeneration) return;
    await loadRecordData();
  }

  async function handleChannelSelect(channel: VideoDeviceChannelResultVO) {
    const transitionGeneration = invalidatePlaybackLoads();
    const currentOwner = activeDevicePlaybackOwner;
    const nextOwner = createDevicePlaybackOwner(channel);
    recordFiles.value = [];
    await stopPlayback({
      invalidateLoads: false,
      waitForDeviceControls: isSameDevicePlaybackTuple(currentOwner, nextOwner),
    });
    if (transitionGeneration !== playbackLoadGeneration) return;
    selectedChannel.value = channel;
    // 倍速是针对某一路会话选的，换通道回到标准回放，避免带着 8 倍速去起一个新设备
    deviceFetchSpeed.value = 1;
    await refreshDeviceCapability(channel.deviceIdentification);
    await loadRecordData();
  }

  /**
   * 查询设备接入协议能力，决定「设备录像」这个入口给不给。
   * 查询失败一律当作不支持——这个开关只影响入口可见性，宁缺勿滥。
   */
  async function refreshDeviceCapability(deviceIdentification?: string) {
    if (!deviceIdentification) {
      devicePlaybackSupported.value = false;
      deviceRecordSearchSupported.value = false;
    } else {
      try {
        const result = await fetchDeviceCapability(deviceIdentification);
        devicePlaybackSupported.value = !!result?.playback;
        deviceRecordSearchSupported.value = !!result?.deviceRecordSearch;
      } catch {
        devicePlaybackSupported.value = false;
        deviceRecordSearchSupported.value = false;
      }
    }
    // 已经停在设备回放上又切到不支持的通道时，把用户带回云端，而不是留在一个死掉的模式里
    if (!deviceModeAvailable.value) {
      if (playbackType.value === 'device') {
        playbackType.value = 'cloud';
      }
      return;
    }
    // 换回支持设备录像的通道时，把用户先前选的模式还回去
    if (playbackType.value !== preferredPlaybackType.value) {
      playbackType.value = preferredPlaybackType.value;
    }
  }

  // ─── Load record data based on type ──────────
  async function loadRecordData() {
    if (!selectedChannel.value) return;

    const owner = createDevicePlaybackOwner(selectedChannel.value, deviceSessionKind.value);
    if (!owner) return;

    const snapshot: PlaybackLoadSnapshot = Object.freeze({
      generation: ++playbackLoadGeneration,
      mode: playbackType.value,
      owner,
      date: selectedDate.value.format('YYYY-MM-DD'),
    });
    filesLoading.value = true;

    if (snapshot.mode === 'cloud') {
      await loadCloudRecords(snapshot);
    } else {
      await enqueueDeviceLoad(snapshot);
    }
  }

  async function loadCloudRecords(snapshot: PlaybackLoadSnapshot) {
    try {
      const res = await listByDate(
        snapshot.owner.deviceIdentification,
        snapshot.owner.channelIdentification,
        snapshot.date,
      );
      if (!isCurrentLoad(snapshot)) return;
      recordFiles.value = res || [];
    } catch {
      if (!isCurrentLoad(snapshot)) return;
      recordFiles.value = [];
      createMessage.error(t('video.record.playback.noRecordData'));
    } finally {
      if (isCurrentLoad(snapshot)) filesLoading.value = false;
    }
  }

  function enqueueDeviceLoad(snapshot: PlaybackLoadSnapshot): Promise<void> {
    return enqueuePlaybackTupleOperation(snapshot.owner, async () => {
      if (!isCurrentLoad(snapshot)) return;
      await loadDeviceRecords(snapshot);
    });
  }

  /**
   * 拉取设备上的录像时段。检索失败只清空列表，不影响后续起播——
   * 两件事互相独立，一个坏掉不该把另一个也拖下水。
   */
  async function loadDeviceRecordSegments(
    snapshot: PlaybackLoadSnapshot,
    startTime: string,
    endTime: string,
  ) {
    const { owner } = snapshot;
    deviceRecordsLoading.value = true;
    try {
      const records = await deviceRecordList({
        deviceIdentification: owner.deviceIdentification,
        channelIdentification: owner.channelIdentification,
        startTime,
        endTime,
      });
      if (!isCurrentLoad(snapshot)) return;
      deviceRecords.value = records || [];
    } catch {
      if (isCurrentLoad(snapshot)) {
        deviceRecords.value = [];
        createMessage.error(t('video.record.playback.queryDeviceRecordFailed'));
      }
    } finally {
      if (isCurrentLoad(snapshot)) {
        deviceRecordsLoading.value = false;
      }
    }
  }

  async function loadDeviceRecords(snapshot: PlaybackLoadSnapshot) {
    const { owner, date } = snapshot;
    const startTime = `${date} 00:00:00`;
    const endTime = `${date} 23:59:59`;

    if (deviceRecordSearchSupported.value) {
      await loadDeviceRecordSegments(snapshot, startTime, endTime);
    }
    // 只能检索不能起播的协议（ONVIF Profile G）到此为止，别去调一个注定失败的起播
    if (!devicePlaybackSupported.value) {
      filesLoading.value = false;
      return;
    }

    createMessage.info(t('video.record.playback.loading'));

    let result: PlaybackResultVO;
    try {
      // Device playback returns one stream for the selected range, not a record-file result list.
      result =
        owner.kind === 'download'
          ? await downloadStart({
              deviceIdentification: owner.deviceIdentification,
              channelIdentification: owner.channelIdentification,
              startTime,
              endTime,
              downloadSpeed: deviceFetchSpeed.value,
            })
          : await playbackStart({
              deviceIdentification: owner.deviceIdentification,
              channelIdentification: owner.channelIdentification,
              startTime,
              endTime,
            });
    } catch {
      if (isCurrentLoad(snapshot)) {
        createMessage.error(t('video.record.playback.queryDeviceRecordFailed'));
        recordFiles.value = [];
        filesLoading.value = false;
      }
      return;
    }

    try {
      if (!isCurrentLoad(snapshot)) {
        await stopDevicePlaybackOwner(owner);
        return;
      }

      const selection = resolveDevicePlaybackSelection(
        result,
        currentPlayerType.value as ResolvablePlayerType,
        pageProtocol,
      );

      if (!isCurrentLoad(snapshot)) {
        await stopDevicePlaybackOwner(owner);
        return;
      }

      persistPlaybackPlayerType(selection.playerType);
      activeDevicePlaybackOwner = owner;
      devicePlaybackResult.value = result;
      devicePlaybackStartSeconds.value = timeToSeconds(startTime);
      recordFiles.value = [];
      acceptPlaybackPlayer(selection.url, selection.playerType, snapshot.mode, owner);
      playbackStatus.value = 'loading';
      startPlayTimeTracking(startTime);
      filesLoading.value = false;
    } catch (error) {
      await stopDevicePlaybackOwner(owner);

      let isCurrent = false;
      try {
        isCurrent = isCurrentLoad(snapshot);
      } catch {
        // Preserve the original post-start failure after exact backend cleanup.
      }
      if (isCurrent) {
        if (activeDevicePlaybackOwner === owner) activeDevicePlaybackOwner = null;
        resetPlaybackSessionState(true);
        recordFiles.value = [];
      }

      if (error instanceof PlayUrlResolutionError) {
        if (isCurrent) setPlayUrlError();
        return;
      }
      throw error;
    }
  }

  // ─── Cloud file playback ──────────────────
  async function handleFileSelect(file: VideoRecordFileResultVO) {
    if (!file.id) return;
    const fileId = file.id;
    const loadGeneration = playbackLoadGeneration;
    const requestGeneration = ++cloudFileRequestGeneration;
    const previousPlayer = playerRef.value;
    activePlayerEventBridge.value = null;
    activeFileId.value = '';
    videoUrl.value = '';
    playUrlError.value = '';
    currentPlayTime.value = 0;
    currentSpeed.value = 1;
    playbackStatus.value = 'loading';
    stopPlayTimeTracking();
    void destroyPlaybackPlayer(previousPlayer);

    const isCurrentRequest = () =>
      requestGeneration === cloudFileRequestGeneration &&
      loadGeneration === playbackLoadGeneration &&
      playbackType.value === 'cloud';

    try {
      const url = await getFilePlayUrl(fileId);
      if (!isCurrentRequest()) return;
      if (url) {
        activeFileId.value = fileId;
        // Set initial play time from file start
        currentPlayTime.value = timeToSeconds(file.startTime || '');
        acceptPlaybackPlayer(url, currentPlayerType.value, 'cloud', null);
      } else {
        createMessage.error(t('video.record.playback.playbackFailed'));
        playbackStatus.value = 'idle';
      }
    } catch {
      if (!isCurrentRequest()) return;
      createMessage.error(t('video.record.playback.playbackFailed'));
      playbackStatus.value = 'idle';
    }
  }

  async function handleFileDownload(file: VideoRecordFileResultVO) {
    if (!file.id) return;
    try {
      const url = await getDownloadUrl(file.id);
      if (url) {
        window.open(url, '_blank');
        createMessage.success(t('video.record.playback.downloadStarted'));
      }
    } catch (e) {
      createMessage.error(t('video.record.playback.playbackFailed'));
    }
  }

  // ─── Playback Controls ──────────────────
  async function handlePlay() {
    if (playbackType.value === 'device') {
      const owner = activeDevicePlaybackOwner;
      if (!owner || !devicePlaybackResult.value) return;
      if (rejectDeviceTransport(owner)) return;
      const controlGeneration = ++transportControlGeneration;
      try {
        await enqueueDevicePlaybackControl(owner, () =>
          playbackResume(owner.deviceIdentification, owner.channelIdentification),
        );
      } catch {
        if (isActiveDevicePlayback(owner) && controlGeneration === transportControlGeneration) {
          createMessage.error(t('video.record.playback.playbackFailed'));
        }
        return;
      }
      if (!isActiveDevicePlayback(owner) || controlGeneration !== transportControlGeneration) {
        return;
      }
      // 设备端恢复推流即可；重建播放器会断开仍在接收的媒体连接。
      playbackStatus.value = 'playing';
      return;
    }

    try {
      await Promise.resolve(playerRef.value?.play?.());
      playbackStatus.value = 'playing';
    } catch {
      createMessage.error(t('video.record.playback.playbackFailed'));
    }
  }

  async function handlePause() {
    if (playbackType.value === 'device') {
      const owner = activeDevicePlaybackOwner;
      if (!owner || !devicePlaybackResult.value) return;
      if (rejectDeviceTransport(owner)) return;
      const controlGeneration = ++transportControlGeneration;
      try {
        await enqueueDevicePlaybackControl(owner, () =>
          playbackPause(owner.deviceIdentification, owner.channelIdentification),
        );
      } catch {
        if (isActiveDevicePlayback(owner) && controlGeneration === transportControlGeneration) {
          createMessage.error(t('video.record.playback.playbackFailed'));
        }
        return;
      }
      if (!isActiveDevicePlayback(owner) || controlGeneration !== transportControlGeneration) {
        return;
      }
      // 由设备暂停发帧，保留播放器连接，避免触发媒体节点的无读者关闭。
      playbackStatus.value = 'paused';
      return;
    }

    try {
      playerRef.value?.pause?.();
      playbackStatus.value = 'paused';
    } catch {
      createMessage.error(t('video.record.playback.playbackFailed'));
    }
  }

  async function handleStop() {
    await stopPlayback();
    createMessage.info(t('video.record.playback.playbackStopped'));
  }

  interface StopPlaybackOptions {
    destroyPlayer?: boolean;
    invalidateLoads?: boolean;
    resetWebRtc?: boolean;
    waitForDeviceControls?: boolean;
  }

  function resetPlaybackSessionState(resetWebRtc: boolean) {
    invalidatePlaybackControls();
    cloudFileRequestGeneration += 1;
    activePlayerEventBridge.value = null;
    devicePlaybackResult.value = null;
    videoUrl.value = '';
    playUrlError.value = '';
    playbackStatus.value = 'idle';
    activeFileId.value = '';
    currentPlayTime.value = 0;
    currentSpeed.value = 1;
    devicePlaybackStartSeconds.value = 0;
    filesLoading.value = false;
    if (resetWebRtc && currentPlayerType.value === VideoPlayerType.WEBRTC) {
      currentPlayerType.value = VideoPlayerType.JESSIBUCA;
      persistPlaybackPlayerType(currentPlayerType.value);
    }
    stopPlayTimeTracking();
  }

  async function stopPlayback(options: StopPlaybackOptions = {}) {
    const {
      destroyPlayer = true,
      invalidateLoads = true,
      resetWebRtc = true,
      waitForDeviceControls = true,
    } = options;
    if (invalidateLoads) invalidatePlaybackLoads();

    // Keep the original frozen owner identity while its tuple cleanup is enqueued.
    const owner = activeDevicePlaybackOwner;
    const player = playerRef.value;
    activeDevicePlaybackOwner = null;
    resetPlaybackSessionState(resetWebRtc);
    const cleanup = owner
      ? enqueuePlaybackTupleOperation(owner, () => stopDevicePlaybackOwner(owner))
      : null;
    let backendCleanup = Promise.resolve();
    if (cleanup && waitForDeviceControls) {
      backendCleanup = cleanup;
    }

    await Promise.all([
      backendCleanup,
      destroyPlayer ? destroyPlaybackPlayer(player) : Promise.resolve(),
    ]);
  }

  async function handleSeekForward() {
    const seekSeconds = 30;
    if (playbackType.value === 'device') {
      const owner = activeDevicePlaybackOwner;
      if (!owner) return;
      if (rejectDeviceTransport(owner)) return;
      const controlGeneration = ++seekControlGeneration;
      const newTime = currentPlayTime.value + seekSeconds;
      try {
        await enqueueDevicePlaybackControl(owner, () =>
          playbackSeek(
            owner.deviceIdentification,
            owner.channelIdentification,
            toPlaybackSeekOffset(newTime, devicePlaybackStartSeconds.value),
          ),
        );
        if (isActiveDevicePlayback(owner) && controlGeneration === seekControlGeneration) {
          currentPlayTime.value = newTime;
        }
      } catch {
        if (isActiveDevicePlayback(owner) && controlGeneration === seekControlGeneration) {
          createMessage.error(t('video.record.playback.seekFailed'));
        }
      }
    } else {
      // Cloud: advance current play time (player handles natively)
      currentPlayTime.value += seekSeconds;
    }
  }

  async function handleSeekBackward() {
    const seekSeconds = 30;
    if (playbackType.value === 'device') {
      const owner = activeDevicePlaybackOwner;
      if (!owner) return;
      if (rejectDeviceTransport(owner)) return;
      const controlGeneration = ++seekControlGeneration;
      const newTime = Math.max(0, currentPlayTime.value - seekSeconds);
      try {
        await enqueueDevicePlaybackControl(owner, () =>
          playbackSeek(
            owner.deviceIdentification,
            owner.channelIdentification,
            toPlaybackSeekOffset(newTime, devicePlaybackStartSeconds.value),
          ),
        );
        if (isActiveDevicePlayback(owner) && controlGeneration === seekControlGeneration) {
          currentPlayTime.value = newTime;
        }
      } catch {
        if (isActiveDevicePlayback(owner) && controlGeneration === seekControlGeneration) {
          createMessage.error(t('video.record.playback.seekFailed'));
        }
      }
    } else {
      currentPlayTime.value = Math.max(0, currentPlayTime.value - seekSeconds);
    }
  }

  /**
   * 切换取流倍速。这不是会话内调速，而是换一种 INVITE 会话（PLAYBACK ↔ DOWNLOAD），
   * 所以必须先停掉当前会话再整段重起，不能沿用现有流。
   */
  async function handleDeviceFetchSpeedChange(speed: number) {
    if (deviceFetchSpeed.value === speed) return;
    deviceFetchSpeed.value = speed;
    if (playbackType.value !== 'device') return;
    await stopPlayback();
    await loadRecordData();
  }

  async function handleSpeedChange(speed: number) {
    if (playbackType.value === 'device') {
      const owner = activeDevicePlaybackOwner;
      if (!owner) return;
      if (rejectDeviceTransport(owner)) return;
      const controlGeneration = ++speedControlGeneration;
      try {
        await enqueueDevicePlaybackControl(owner, () =>
          playbackSpeed(owner.deviceIdentification, owner.channelIdentification, speed),
        );
        if (isActiveDevicePlayback(owner) && controlGeneration === speedControlGeneration) {
          currentSpeed.value = speed;
        }
      } catch {
        if (isActiveDevicePlayback(owner) && controlGeneration === speedControlGeneration) {
          createMessage.error(t('video.record.playback.playbackFailed'));
        }
      }
      return;
    }

    currentSpeed.value = speed;
    // Cloud: handled natively by player (playbackRate)
  }

  async function handleTimelineSeek(seconds: number) {
    if (playbackType.value === 'device') {
      const owner = activeDevicePlaybackOwner;
      if (!owner) return;
      if (rejectDeviceTransport(owner)) return;
      const controlGeneration = ++seekControlGeneration;
      try {
        await enqueueDevicePlaybackControl(owner, () =>
          playbackSeek(
            owner.deviceIdentification,
            owner.channelIdentification,
            toPlaybackSeekOffset(seconds, devicePlaybackStartSeconds.value),
          ),
        );
        if (isActiveDevicePlayback(owner) && controlGeneration === seekControlGeneration) {
          currentPlayTime.value = seconds;
        }
      } catch {
        if (isActiveDevicePlayback(owner) && controlGeneration === seekControlGeneration) {
          createMessage.error(t('video.record.playback.seekFailed'));
        }
      }
    } else {
      // Cloud mode: find the file that contains this time, play it
      currentPlayTime.value = seconds;
      const file = recordFiles.value.find((f) => {
        const start = timeToSeconds(f.startTime || '');
        const end = timeToSeconds(f.endTime || '');
        return seconds >= start && seconds <= end;
      });
      if (file && file.id) {
        handleFileSelect(file);
      }
    }
  }

  function handleScreenshot() {
    playerRef.value?.screenshot?.(`playback_${dayjs().format('YYYYMMDDHHmmss')}`);
    createMessage.success(t('video.record.playback.screenshotSaved'));
  }

  async function handleDownloadCurrent() {
    if (activeFileId.value) {
      try {
        const url = await getDownloadUrl(activeFileId.value);
        if (url) {
          window.open(url, '_blank');
          createMessage.success(t('video.record.playback.downloadStarted'));
        }
      } catch (e) {
        createMessage.error(t('video.record.playback.playbackFailed'));
      }
    }
  }

  function handleFullscreen() {
    playerRef.value?.fullscreen?.();
  }

  function handlePlayerTypeChange(type: PlayerType) {
    const availableTypes = getPlaybackPlayerTypes(
      playbackType.value,
      devicePlaybackResult.value,
      pageProtocol,
    );
    if (!availableTypes.includes(type)) return;

    if (playbackType.value === 'device' && devicePlaybackResult.value) {
      const owner = activeDevicePlaybackOwner;
      if (!owner) return;
      try {
        const url = resolveDevicePlaybackUrl(
          devicePlaybackResult.value,
          type as ResolvablePlayerType,
          pageProtocol,
        );
        acceptPlaybackPlayer(url, type, 'device', owner);
      } catch (error) {
        if (!(error instanceof PlayUrlResolutionError)) throw error;
        createMessage.error(t('video.player.missingUrl'));
        return;
      }
    } else if (videoUrl.value) {
      acceptPlaybackPlayer(videoUrl.value, type, 'cloud', null);
    } else {
      currentPlayerType.value = type;
    }
    persistPlaybackPlayerType(type);
  }

  // ─── Player events ──────────────────
  function onPlayerPlay(token: PlaybackPlayerToken) {
    if (!isCurrentPlayerToken(token)) return;
    // 设备端暂停只停止设备发帧，播放器连接仍然保持。播放器可能因此继续
    // 报告 play/playing 事件，不能把已经确认的远端暂停状态覆盖回播放中。
    if (token.mode === 'device' && playbackStatus.value === 'paused') return;
    playbackStatus.value = 'playing';
  }

  function onPlayerPause(token: PlaybackPlayerToken) {
    if (!isCurrentPlayerToken(token)) return;
    if (token.mode === 'device' && playbackStatus.value === 'paused') return;
    playbackStatus.value = 'paused';
  }

  async function onPlayerError(token: PlaybackPlayerToken, _error?: unknown) {
    if (!isCurrentPlayerToken(token)) return;
    if (token.mode === 'device' && token.owner) {
      await stopPlayback();
      return;
    }
    playbackStatus.value = 'stopped';
  }

  // ─── Play time tracking for device playback ──
  function startPlayTimeTracking(startTime: string) {
    stopPlayTimeTracking();
    const startSec = timeToSeconds(startTime);
    currentPlayTime.value = startSec;

    playTimeTimer = setInterval(() => {
      if (playbackStatus.value === 'playing') {
        currentPlayTime.value += currentSpeed.value;
      }
    }, 1000);
  }

  function stopPlayTimeTracking() {
    if (playTimeTimer) {
      clearInterval(playTimeTimer);
      playTimeTimer = null;
    }
  }

  // ─── Keyboard shortcuts ──────────────────
  function handleKeydown(e: KeyboardEvent) {
    // Ignore if user is typing in an input
    if (['INPUT', 'TEXTAREA', 'SELECT'].includes((e.target as HTMLElement)?.tagName)) return;

    switch (e.code) {
      case 'Space':
        e.preventDefault();
        if (playbackStatus.value === 'playing') {
          handlePause();
        } else if (videoUrl.value) {
          handlePlay();
        }
        break;
      case 'ArrowLeft':
        e.preventDefault();
        handleSeekBackward();
        break;
      case 'ArrowRight':
        e.preventDefault();
        handleSeekForward();
        break;
      case 'ArrowUp':
        e.preventDefault();
        {
          const speeds = [0.25, 0.5, 1, 2, 4];
          const idx = speeds.indexOf(currentSpeed.value);
          if (idx < speeds.length - 1) {
            handleSpeedChange(speeds[idx + 1]);
          }
        }
        break;
      case 'ArrowDown':
        e.preventDefault();
        {
          const speeds = [0.25, 0.5, 1, 2, 4];
          const idx = speeds.indexOf(currentSpeed.value);
          if (idx > 0) {
            handleSpeedChange(speeds[idx - 1]);
          }
        }
        break;
    }
  }

  // ─── Watch playback type switch ──────────
  watch(playbackType, async (nextMode) => {
    if (nextMode !== 'device') deviceFetchSpeed.value = 1;
    const transitionGeneration = invalidatePlaybackLoads();
    recordFiles.value = [];
    const nextPlayerType = getPlaybackPlayerTypeForMode(nextMode, currentPlayerType.value);

    await stopPlayback({ invalidateLoads: false, resetWebRtc: false });
    if (transitionGeneration !== playbackLoadGeneration) return;

    currentPlayerType.value = nextPlayerType;
    persistPlaybackPlayerType(nextPlayerType);
    await loadRecordData();
  });

  // ─── Lifecycle ──────────────────
  onMounted(() => {
    window.addEventListener('keydown', handleKeydown);
  });

  onUnmounted(() => {
    window.removeEventListener('keydown', handleKeydown);
    stopPlayback({ waitForDeviceControls: false });
    stopPlayTimeTracking();
  });
</script>

<style lang="less" scoped>
  @primary: #5d87ff;
  @success: #13deb9;
  @warning: #ffae1f;
  @danger: #fa896b;
  @radius-lg: 16px;
  @shadow-card: 0 2px 12px rgba(0, 0, 0, 0.04);

  .playback-page {
    padding: 0 !important;
  }

  .playback-layout {
    display: flex;
    height: 100%;
    gap: 16px;
    padding: 16px;
  }

  // ─── Left Panel ──────────────────
  .playback-left {
    width: 300px;
    flex-shrink: 0;
    display: flex;
    flex-direction: column;
  }

  .left-card {
    height: 100%;
    display: flex;
    flex-direction: column;
    border-radius: @radius-lg;
    box-shadow: @shadow-card;
    border: none;

    :deep(.ant-card-body) {
      flex: 1;
      display: flex;
      flex-direction: column;
      padding: 16px;
      overflow: hidden;
    }
  }

  .left-section {
    margin-bottom: 16px;
    flex-shrink: 0;

    &.channel-section {
      flex: 1;
      min-height: 0;
      display: flex;
      flex-direction: column;
      overflow: hidden;
    }

    &.file-section {
      flex: 0 0 auto;
      max-height: 200px;
      display: flex;
      flex-direction: column;
      overflow: hidden;
      border-top: 1px solid #f0f2f5;
      padding-top: 12px;
    }
  }

  .section-label {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 13px;
    font-weight: 600;
    color: #2a3547;
    margin-bottom: 8px;

    .anticon {
      color: @primary;
    }
  }

  .type-radio {
    width: 100%;

    :deep(.ant-radio-button-wrapper) {
      width: 50%;
      text-align: center;
      font-size: 12px;
      border-radius: 8px !important;
      border: 1px solid #e8ecf1 !important;

      &:first-child {
        border-right: none !important;
        border-radius: 8px 0 0 8px !important;
      }

      &:last-child {
        border-radius: 0 8px 8px 0 !important;
      }

      &.ant-radio-button-wrapper-checked {
        background: @primary;
        border-color: @primary !important;
        color: #fff;
      }
    }
  }

  // ─── Right Panel ──────────────────
  .playback-right {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  :deep(.ant-card) {
    border-radius: @radius-lg;
    box-shadow: @shadow-card;
    border: none;
  }

  .player-card {
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;

    :deep(.ant-card-head) {
      flex-shrink: 0;
      border-bottom: 1px solid #f0f2f5;
      padding: 12px 20px;
      min-height: auto;

      .ant-card-head-title {
        padding: 0;
      }
    }

    :deep(.ant-card-body) {
      flex: 1;
      display: flex;
      flex-direction: column;
      padding: 0;
      min-height: 0;
    }
  }

  .player-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
  }

  .player-title {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 14px;
    font-weight: 600;
    color: #2a3547;

    .anticon {
      color: @primary;
    }
  }

  .player-area {
    flex: 1;
    min-height: 0;
    position: relative;
  }

  .player-placeholder {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    height: 100%;
    min-height: 300px;
    background: linear-gradient(135deg, #f6f8fb 0%, #eef2f8 100%);
    border-radius: 0 0 @radius-lg @radius-lg;

    .placeholder-icon {
      width: 80px;
      height: 80px;
      border-radius: 50%;
      background: linear-gradient(135deg, #e0e9ff 0%, #c5d6ff 100%);
      display: flex;
      align-items: center;
      justify-content: center;
      margin-bottom: 16px;

      .anticon {
        font-size: 36px;
        color: @primary;
      }
    }

    .placeholder-text {
      font-size: 15px;
      font-weight: 500;
      color: #5a6a85;
      margin-bottom: 8px;
    }

    .placeholder-hint {
      font-size: 12px;
      color: #a8b4c0;
    }
  }

  .timeline-card {
    flex-shrink: 0;

    :deep(.ant-card-body) {
      padding: 12px 16px;
    }
  }

  .controls-card {
    flex-shrink: 0;

    :deep(.ant-card-body) {
      padding: 8px 12px;
    }
  }

  .device-fetch-hint {
    margin-top: 6px;
    color: rgb(0 0 0 / 45%);
    font-size: 12px;
    line-height: 1.5;
  }

  .device-record-alert {
    margin-bottom: 8px;
  }

  .device-record-list {
    max-height: 260px;
    overflow-y: auto;
    margin: 0;
    padding: 0;
    list-style: none;

    li {
      padding: 8px 10px;
      border-radius: 4px;
      background: @component-background;
      border: 1px solid @border-color-split;

      & + li {
        margin-top: 6px;
      }
    }
  }

  .device-record-time {
    font-variant-numeric: tabular-nums;
    font-weight: 500;
  }

  .device-record-name {
    margin-top: 2px;
    font-size: 12px;
    color: @text-color-secondary;
  }
</style>
