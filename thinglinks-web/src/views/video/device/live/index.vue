<template>
  <div class="live-monitor">
    <!-- Left: Source Tree Panel -->
    <div class="live-monitor__left" :class="{ 'live-monitor__left--collapsed': leftCollapsed }">
      <div v-show="!leftCollapsed" class="live-monitor__left-content">
        <SourceTree @play-source="handlePlaySource" />
      </div>
      <div class="live-monitor__left-toggle" @click="leftCollapsed = !leftCollapsed">
        <Icon
          :icon="leftCollapsed ? 'ant-design:right-outlined' : 'ant-design:left-outlined'"
          :size="12"
        />
      </div>
    </div>

    <!-- Center: Split-Screen Grid -->
    <div class="live-monitor__center">
      <!-- Top Toolbar -->
      <div class="live-monitor__toolbar">
        <div class="live-monitor__toolbar-left">
          <span class="live-monitor__toolbar-title">
            <Icon icon="ant-design:appstore-outlined" :size="16" color="#5d87ff" />
            {{ t('video.device.live.table.title') }}
          </span>
          <a-tag color="blue">{{ playingCount }} / {{ currentLayout }}</a-tag>
        </div>
        <div class="live-monitor__toolbar-right">
          <!-- Layout Switcher -->
          <a-radio-group
            v-model:value="currentLayout"
            size="small"
            button-style="solid"
            class="live-monitor__layout-switch"
          >
            <a-tooltip :title="t('video.device.live.grid.layout1')">
              <a-radio-button :value="1">
                <Icon icon="ant-design:border-outlined" :size="14" />
              </a-radio-button>
            </a-tooltip>
            <a-tooltip :title="t('video.device.live.grid.layout4')">
              <a-radio-button :value="4">
                <Icon icon="ant-design:appstore-outlined" :size="14" />
              </a-radio-button>
            </a-tooltip>
            <a-tooltip :title="t('video.device.live.grid.layout9')">
              <a-radio-button :value="9">
                <Icon icon="ant-design:table-outlined" :size="14" />
              </a-radio-button>
            </a-tooltip>
            <a-tooltip :title="t('video.device.live.grid.layout16')">
              <a-radio-button :value="16">
                <Icon icon="ant-design:block-outlined" :size="14" />
              </a-radio-button>
            </a-tooltip>
            <a-tooltip title="1+2">
              <a-radio-button value="3-1">
                <Icon icon="ant-design:pic-left-outlined" :size="14" />
              </a-radio-button>
            </a-tooltip>
            <a-tooltip title="1+3">
              <a-radio-button value="4-1">
                <Icon icon="ant-design:layout-outlined" :size="14" />
              </a-radio-button>
            </a-tooltip>
          </a-radio-group>

          <!-- Auto Fill -->
          <a-tooltip :title="t('video.device.live.grid.autoFillDesc')">
            <a-button
              size="small"
              type="primary"
              ghost
              @click="handleAutoFill"
              :loading="autoFilling"
            >
              <template #icon><Icon icon="ant-design:thunderbolt-outlined" :size="14" /></template>
              {{ t('video.device.live.grid.autoFill') }}
            </a-button>
          </a-tooltip>

          <!-- Player Type Global -->
          <a-select
            :value="globalPlayerType"
            size="small"
            :options="playerTypeOptions"
            style="width: 110px"
            @change="onGlobalPlayerChange"
          />

          <!-- Fullscreen Toggle -->
          <a-tooltip :title="t('video.device.live.grid.fullscreen')">
            <a-button size="small" @click="toggleFullscreen">
              <template #icon>
                <Icon
                  :icon="
                    isFullscreen
                      ? 'ant-design:fullscreen-exit-outlined'
                      : 'ant-design:fullscreen-outlined'
                  "
                  :size="14"
                />
              </template>
            </a-button>
          </a-tooltip>

          <!-- Keyboard Shortcut Help -->
          <a-tooltip :title="t('video.device.live.shortcut.title')">
            <a-button size="small" @click="showShortcutHelp = !showShortcutHelp">
              <template #icon><Icon icon="ant-design:info-circle-outlined" :size="14" /></template>
            </a-button>
          </a-tooltip>

          <!-- Clear All -->
          <a-tooltip :title="t('video.device.live.grid.clearAll')">
            <a-button size="small" danger @click="handleClearAll">
              <template #icon><Icon icon="ant-design:clear-outlined" :size="14" /></template>
            </a-button>
          </a-tooltip>
        </div>
      </div>

      <!-- Shortcut Help Banner -->
      <div v-if="showShortcutHelp" class="live-monitor__shortcut-help">
        <div class="live-monitor__shortcut-help-content">
          <span
            ><kbd>&larr;</kbd><kbd>&uarr;</kbd><kbd>&darr;</kbd><kbd>&rarr;</kbd>
            {{ t('video.device.live.shortcut.arrowKeys') }}</span
          >
          <span><kbd>Enter</kbd> {{ t('video.device.live.shortcut.enter') }}</span>
          <span><kbd>Delete</kbd> {{ t('video.device.live.shortcut.delete') }}</span>
          <span><kbd>Esc</kbd> {{ t('video.device.live.shortcut.escape') }}</span>
          <span
            ><kbd>1</kbd><kbd>4</kbd><kbd>9</kbd> {{ t('video.device.live.shortcut.number') }}</span
          >
        </div>
        <Icon
          icon="ant-design:close-outlined"
          :size="12"
          class="live-monitor__shortcut-close"
          @click="showShortcutHelp = false"
        />
      </div>

      <!-- Video Grid -->
      <div
        ref="gridRef"
        class="live-monitor__grid"
        :class="[gridLayoutClass, { 'live-monitor__grid--maximized': maximizedIndex !== null }]"
        tabindex="0"
        @keydown="onKeyDown"
      >
        <VideoCell
          v-for="cell in visibleCells"
          :ref="(el: any) => { if (el) cellRefs[cell.index] = el; }"
          :key="cell.index"
          :cellIndex="cell.index"
          :source="cell.source"
          :active="activeIndex === cell.index"
          :playerType="globalPlayerType"
          :playUrl="cell.playUrl"
          :playerToken="cell.playerToken"
          :status="cell.status"
          :errorMsg="cell.errorMsg"
          :layout="maximizedIndex !== null ? 1 : cellCount"
          :class="{ 'video-cell--maximized': maximizedIndex === cell.index }"
          @select="handleCellSelect(cell.index)"
          @close="handleCellClose(cell.index)"
          @drop="(source) => handleCellDrop(cell.index, source)"
          @swap="(fromIndex) => handleCellSwap(cell.index, fromIndex)"
          @retry="handleCellRetry(cell.index)"
          @show-urls="handleShowUrls(cell.index)"
          @playing="(identity) => handleCellPlaying(cell.index, identity)"
          @media-ready="(identity) => handleCellMediaReady(cell.index, identity)"
          @media-unavailable="(identity) => handleCellMediaUnavailable(cell.index, identity)"
          @player-change="(identity) => handleCellPlayerChange(cell.index, identity)"
          @error="(signal) => handleCellError(cell.index, signal)"
          @dblclick="handleCellDblClick(cell.index)"
        />
      </div>
    </div>

    <!-- Right: Control Panel -->
    <div class="live-monitor__right" :class="{ 'live-monitor__right--collapsed': rightCollapsed }">
      <div class="live-monitor__right-toggle" @click="rightCollapsed = !rightCollapsed">
        <Icon
          :icon="rightCollapsed ? 'ant-design:left-outlined' : 'ant-design:right-outlined'"
          :size="12"
        />
      </div>
      <div v-show="!rightCollapsed" class="live-monitor__right-content">
        <ControlPanel
          :activeSource="activeCell?.source ?? null"
          :playerType="globalPlayerType"
          :streamInfo="activeCell?.streamInfo ?? null"
          :cellStatus="activeCell?.status ?? 'empty'"
          :mediaReady="activeCell?.mediaReady ?? false"
          :webrtcDisabled="webrtcDisabled"
          :talkState="talkState"
          :talkElapsed="talkElapsed"
          :talkError="talkError"
          :talkDisabledReason="talkDisabledReason"
          :audioInputs="talkAudioInputs"
          :selectedAudioInputId="selectedTalkAudioInputId"
          @update:player-type="onGlobalPlayerChange"
          @talk-start="handleTalkStart"
          @talk-stop="handleTalkStop"
          @select-audio-input="selectTalkAudioInput"
          @snapshot="handleSnapshot"
          @fullscreen="handleCellFullscreen"
          @close-cell="handleCloseActiveCell"
        />
      </div>
    </div>

    <!-- Stream URLs Modal -->
    <BasicModal
      @register="registerUrlModal"
      :title="t('video.device.live.streamUrls')"
      :footer="null"
      :destroyOnClose="true"
      :width="700"
    >
      <div v-if="urlModalInfo" class="url-modal">
        <a-descriptions bordered size="small" :column="1">
          <template v-for="(urlObj, protocol) in urlModalUrls" :key="protocol">
            <a-descriptions-item v-if="urlObj" :label="protocol">
              <a-typography-paragraph
                :copyable="{ text: urlObj }"
                :ellipsis="true"
                :content="urlObj"
                style="margin-bottom: 0"
              />
            </a-descriptions-item>
          </template>
        </a-descriptions>
      </div>
      <a-empty v-else :description="t('video.device.live.noStream')" />
    </BasicModal>
  </div>
</template>

<script lang="ts">
  import { defineComponent, ref, computed, watch, onMounted, onBeforeUnmount } from 'vue';
  import { useI18n } from '/@/hooks/web/useI18n';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { Icon } from '/@/components/Icon';
  import { BasicModal, useModal } from '/@/components/Modal';
  import { playStart, playStop } from '/@/api/video/stream/play';
  import { getPlayUrl as proxyGetPlayUrl } from '/@/api/video/media/proxy';
  import { getPlayUrl as pushGetPlayUrl } from '/@/api/video/media/push';
  import { page as channelPage } from '/@/api/video/device/channel';
  import { capability as fetchDeviceCapability } from '/@/api/video/device/info';
  import SourceTree from './components/SourceTree.vue';
  import VideoCell from './components/VideoCell.vue';
  import ControlPanel from './components/ControlPanel.vue';
  import {
    PlayUrlResolutionError,
    resolvePlayUrl as resolvePlayerUrl,
    type PageProtocol,
  } from '/@/components/video/player/resolvePlayUrl';
  import type { PlayerType } from '/@/components/video/player/types';
  import { useTalk } from './hooks/useTalk';
  import {
    canUseGlobalWebRtc,
    getTalkDisabledReason,
    GB28181_PROTOCOL,
    type StreamSource,
    type GridCell,
    type LayoutType,
    type CellStatus,
  } from './types';

  export default defineComponent({
    name: 'VideoDeviceLive',
    components: { Icon, BasicModal, SourceTree, VideoCell, ControlPanel },
    setup() {
      const { t } = useI18n();
      const { createConfirm, createMessage } = useMessage();
      const [registerUrlModal, { openModal: openUrlModal }] = useModal();
      const {
        state: talkState,
        elapsed: talkElapsed,
        error: talkError,
        audioInputs: talkAudioInputs,
        selectedAudioInputId: selectedTalkAudioInputId,
        setDisabledReason: setTalkDisabledReason,
        selectAudioInput: selectTalkAudioInput,
        start: startTalk,
        stop: stopTalk,
        channelChanged: talkChannelChanged,
        playbackInterrupted: talkPlaybackInterrupted,
        dispose: disposeTalk,
      } = useTalk();

      // ==================== Layout State ====================
      const currentLayout = ref<LayoutType>(4);
      const leftCollapsed = ref(false);
      const rightCollapsed = ref(false);
      const isFullscreen = ref(false);
      const gridRef = ref<HTMLElement | null>(null);
      const cellRefs: Record<number, any> = {};
      const globalPlayerType = ref<PlayerType>('jessibuca');
      const activeIndex = ref(0);

      const showShortcutHelp = ref(false);
      const maximizedIndex = ref<number | null>(null);
      const autoFilling = ref(false);

      const gridCols = computed(() => {
        if (maximizedIndex.value !== null) return 1;
        switch (currentLayout.value) {
          case 1:
            return 1;
          case 4:
            return 2;
          case 9:
            return 3;
          case 16:
            return 4;
          case '3-1':
            return 2;
          case '4-1':
            return 2;
          default:
            return 2;
        }
      });

      const cellCount = computed(() => getCellCount(currentLayout.value));

      // CSS Grid 布局类名
      const gridLayoutClass = computed(() => {
        if (maximizedIndex.value !== null) return 'live-monitor__grid--maximized';
        const layout = currentLayout.value;
        if (layout === '3-1') return 'live-monitor__grid--layout-3-1';
        if (layout === '4-1') return 'live-monitor__grid--layout-4-1';
        return `live-monitor__grid--layout-${gridCols.value}`;
      });

      // 根据布局获取单元格数量
      function getCellCount(layout: LayoutType): number {
        if (layout === '3-1') return 3;
        if (layout === '4-1') return 4;
        return layout as number;
      }

      const visibleCells = computed(() => {
        if (maximizedIndex.value !== null) {
          const cell = cells.value[maximizedIndex.value];
          return cell ? [cell] : cells.value;
        }
        return cells.value;
      });

      // ==================== Grid Cells ====================
      const cells = ref<GridCell[]>([]);
      let transitionSequence = 0;
      let playerInstanceSequence = 0;
      const cellTransitionTokens = new WeakMap<GridCell, Set<number>>();

      function renewPlayerToken(cell: GridCell, source: StreamSource): void {
        cell.playerToken = `${++playerInstanceSequence}:${cell.loadGeneration}:${sourceKey(
          source,
        )}`;
      }

      function beginCellTransition(targets: GridCell[], clearMediaReady = true): number {
        const token = ++transitionSequence;
        const uniqueTargets = targets.filter((cell, index) => targets.indexOf(cell) === index);
        for (const cell of uniqueTargets) {
          let tokens = cellTransitionTokens.get(cell);
          if (!tokens) {
            tokens = new Set<number>();
            cellTransitionTokens.set(cell, tokens);
          }
          tokens.add(token);
          cell.transitionToken = token;
          if (clearMediaReady) cell.mediaReady = false;
        }
        return token;
      }

      function endCellTransition(targets: GridCell[], token: number): void {
        const uniqueTargets = targets.filter((cell, index) => targets.indexOf(cell) === index);
        for (const cell of uniqueTargets) {
          const tokens = cellTransitionTokens.get(cell);
          tokens?.delete(token);
          if (!tokens?.size) {
            cellTransitionTokens.delete(cell);
            cell.transitionToken = 0;
          } else if (cell.transitionToken === token) {
            const activeTokens = Array.from(tokens);
            cell.transitionToken = activeTokens[activeTokens.length - 1] || 0;
          }
        }
      }

      let visibilityChangeGeneration = 0;

      function visibilityChangedCells(nextMaximizedIndex: number | null): GridCell[] {
        const previousMaximizedIndex = maximizedIndex.value;
        return cells.value.filter((cell) => {
          const wasVisible =
            previousMaximizedIndex === null || cell.index === previousMaximizedIndex;
          const willBeVisible = nextMaximizedIndex === null || cell.index === nextMaximizedIndex;
          return wasVisible !== willBeVisible;
        });
      }

      function commitMaximizedIndex(nextMaximizedIndex: number | null): void {
        for (const cell of visibilityChangedCells(nextMaximizedIndex)) {
          cell.mediaReady = false;
          if (cell.source) renewPlayerToken(cell, cell.source);
        }
        maximizedIndex.value = nextMaximizedIndex;
      }

      function resetMaximizedIndex(): void {
        visibilityChangeGeneration += 1;
        commitMaximizedIndex(null);
      }

      async function requestMaximizedIndex(nextMaximizedIndex: number | null): Promise<void> {
        if (maximizedIndex.value === nextMaximizedIndex) return;
        const changeGeneration = ++visibilityChangeGeneration;
        const changedCells = visibilityChangedCells(nextMaximizedIndex);
        const transitionToken = beginCellTransition(changedCells);
        try {
          await stopTalkForAffectedCells(changedCells, 'playback');
          if (visibilityChangeGeneration !== changeGeneration) return;
          commitMaximizedIndex(nextMaximizedIndex);
        } finally {
          endCellTransition(changedCells, transitionToken);
        }
      }

      function pageProtocol(): PageProtocol {
        if (window.location.protocol === 'https:') return 'https:';
        if (window.location.protocol === 'http:') return 'http:';
        throw new PlayUrlResolutionError('UNSUPPORTED_PAGE_PROTOCOL');
      }

      const webrtcDisabled = computed(() => {
        try {
          return !canUseGlobalWebRtc(cells.value, pageProtocol());
        } catch (_error) {
          return true;
        }
      });

      const playerTypeOptions = computed(() => [
        { label: 'Jessibuca', value: 'jessibuca' },
        { label: 'FLV', value: 'flv' },
        { label: 'HLS', value: 'hls' },
        { label: 'WebRTC', value: 'webrtc', disabled: webrtcDisabled.value },
      ]);

      function initCells(count: number) {
        const oldCells = cells.value;
        const newCells: GridCell[] = [];
        for (let i = 0; i < count; i++) {
          if (i < oldCells.length && oldCells[i].source) {
            // Preserve existing playing cells
            oldCells[i].index = i;
            newCells.push(oldCells[i]);
          } else {
            newCells.push(createEmptyCell(i));
          }
        }
        // Stop streams for cells that are being removed
        for (let i = count; i < oldCells.length; i++) {
          if (oldCells[i].source) {
            oldCells[i].loadGeneration += 1;
            void stopCellStream(oldCells[i]);
          }
        }
        cells.value = newCells;
        // Clean stale cellRefs for removed cells
        for (let i = count; i < oldCells.length; i++) {
          delete cellRefs[i];
        }
        // Adjust active index
        if (activeIndex.value >= count) {
          activeIndex.value = 0;
        }
      }

      function createEmptyCell(index: number, loadGeneration = 0): GridCell {
        return {
          index,
          loadGeneration,
          playerToken: '',
          transitionToken: 0,
          source: null,
          playUrl: '',
          status: 'empty' as CellStatus,
          errorMsg: '',
          streamInfo: null,
          mediaReady: false,
          autoRetryCount: 0,
        };
      }

      // Initialize with 4 cells
      initCells(getCellCount(4));

      let layoutChangeGeneration = 0;
      watch(currentLayout, async (val) => {
        const changeGeneration = layoutChangeGeneration + 1;
        layoutChangeGeneration = changeGeneration;
        const affectedCells = cells.value.filter((cell) => cell.source);
        const transitionToken = beginCellTransition(affectedCells);
        try {
          await stopTalkForAffectedCells(affectedCells, 'channel');
          if (layoutChangeGeneration !== changeGeneration) return;
          resetMaximizedIndex();
          initCells(getCellCount(val));
        } finally {
          endCellTransition(affectedCells, transitionToken);
        }
      });

      const activeCell = computed(() => {
        return cells.value[activeIndex.value] || null;
      });

      const playingCount = computed(() => {
        return cells.value.filter((c) => c.source && c.status === 'playing').length;
      });

      /**
       * 非国标协议的对讲能力只有设备维度这一个信息源（国标是目录同步按通道上报的）。
       * 按设备缓存一次：切格子很频繁，每次都去问一遍等于给接口刷请求；能力位变了刷新页面即可。
       * 查不到或查询失败一律当作不支持——这个开关只影响入口可见性，宁缺勿滥（与回放页同口径）。
       */
      const deviceTalkCapability = ref<Record<string, boolean>>({});

      async function refreshTalkCapability(source: StreamSource | null) {
        const deviceIdentification = source?.deviceIdentification;
        if (
          source?.sourceType !== 'channel' ||
          !deviceIdentification ||
          source.accessProtocol === GB28181_PROTOCOL ||
          deviceIdentification in deviceTalkCapability.value
        ) {
          return;
        }
        let supported = false;
        try {
          const result = await fetchDeviceCapability(deviceIdentification);
          supported = !!result?.broadcast;
        } catch {
          supported = false;
        }
        deviceTalkCapability.value = {
          ...deviceTalkCapability.value,
          [deviceIdentification]: supported,
        };
      }

      watch(
        () => activeCell.value?.source ?? null,
        (source) => void refreshTalkCapability(source),
        { immediate: true },
      );

      const talkDisabledReason = computed(() => {
        const cell = activeCell.value;
        const deviceIdentification = cell?.source?.deviceIdentification;
        const deviceTalkSupported = deviceIdentification
          ? deviceTalkCapability.value[deviceIdentification] ?? null
          : null;
        return getTalkDisabledReason(
          cell?.source || null,
          cell?.status || 'empty',
          cell?.mediaReady || false,
          (cell?.transitionToken || 0) !== 0,
          deviceTalkSupported,
        );
      });

      watch(
        talkDisabledReason,
        (reason) => {
          setTalkDisabledReason(reason);
        },
        { immediate: true },
      );

      // ==================== Stream Play Logic ====================
      async function performStartStream(cell: GridCell, source: StreamSource) {
        // 一次新的加载开始,此前排队的重连计划一律作废(用户换源、手动重试都会走到这里)。
        cancelAutoRetry(cell.index);
        const loadGeneration = cell.loadGeneration + 1;
        const expectedSourceKey = sourceKey(source);
        cell.loadGeneration = loadGeneration;
        renewPlayerToken(cell, source);
        cell.source = source;
        cell.status = 'loading';
        cell.errorMsg = '';
        cell.streamInfo = null;
        cell.playUrl = '';
        cell.mediaReady = false;

        if (globalPlayerType.value === 'webrtc' && source.sourceType !== 'channel') {
          await changeGlobalPlayerType('jessibuca');
          if (!isCurrentCellLoad(cell, loadGeneration, expectedSourceKey)) return;
        }

        let channelStartSucceeded = false;
        try {
          let streamInfo: any;
          if (source.sourceType === 'channel') {
            streamInfo = await playStart({
              deviceIdentification: source.deviceIdentification!,
              channelIdentification: source.channelIdentification!,
            });
            channelStartSucceeded = true;
          } else if (source.sourceType === 'proxy') {
            streamInfo = await proxyGetPlayUrl(source.id || source.proxyId!);
          } else if (source.sourceType === 'push') {
            streamInfo = await pushGetPlayUrl(source.id || source.pushId!);
          }

          if (!isCurrentCellLoad(cell, loadGeneration, expectedSourceKey)) {
            if (channelStartSucceeded) await stopSourceStream(source);
            return;
          }

          cell.streamInfo = streamInfo;
          try {
            cell.playUrl = resolveCellPlayUrl(source, streamInfo, globalPlayerType.value);
            cell.status = 'playing';
          } catch (resolutionError) {
            if (globalPlayerType.value === 'webrtc') {
              await changeGlobalPlayerType('jessibuca');
              if (!isCurrentCellLoad(cell, loadGeneration, expectedSourceKey)) {
                if (channelStartSucceeded) await stopSourceStream(source);
                return;
              }
              if (cell.playUrl) return;
            }
            throw resolutionError;
          }
        } catch (e: any) {
          if (!isCurrentCellLoad(cell, loadGeneration, expectedSourceKey)) return;
          if (channelStartSucceeded) {
            await stopSourceStream(source);
            if (!isCurrentCellLoad(cell, loadGeneration, expectedSourceKey)) return;
          }
          cell.mediaReady = false;
          // 起流失败同样自动重连:设备刚重连、ZLM 刚重启这类场景稍后就能成功,
          // 不该让用户手点。取不到流地址(noStream)是配置/同步问题,重试无益,直接报错。
          if (!(e instanceof PlayUrlResolutionError) && scheduleAutoRetry(cell.index)) return;
          cell.status = 'error';
          cell.errorMsg =
            e instanceof PlayUrlResolutionError
              ? t('video.device.live.noStream')
              : e?.message || t('video.device.live.playFailed');
        }
      }

      const pendingCellStarts = new WeakMap<GridCell, Map<string, Set<Promise<void>>>>();

      function pendingStartsFor(cell: GridCell, expectedSourceKey: string): Promise<void>[] {
        return Array.from(pendingCellStarts.get(cell)?.get(expectedSourceKey) || []);
      }

      function startStream(cell: GridCell, source: StreamSource): Promise<void> {
        const expectedSourceKey = sourceKey(source);
        let startsBySource = pendingCellStarts.get(cell);
        if (!startsBySource) {
          startsBySource = new Map<string, Set<Promise<void>>>();
          pendingCellStarts.set(cell, startsBySource);
        }
        let starts = startsBySource.get(expectedSourceKey);
        if (!starts) {
          starts = new Set<Promise<void>>();
          startsBySource.set(expectedSourceKey, starts);
        }

        const operation = performStartStream(cell, source);
        const trackedOperation = operation.finally(() => {
          starts?.delete(trackedOperation);
          if (!starts?.size) startsBySource?.delete(expectedSourceKey);
          if (!startsBySource?.size) pendingCellStarts.delete(cell);
        });
        starts.add(trackedOperation);
        return trackedOperation;
      }

      function playerUrls(source: StreamSource, info: any): any {
        if (source.sourceType === 'channel') return info;
        return info?.zlmMediaServerStreamInfoList?.[0] || {};
      }

      function resolveCellPlayUrl(source: StreamSource, info: any, playerType: PlayerType): string {
        if (
          playerType === 'native' ||
          (playerType === 'webrtc' && source.sourceType !== 'channel')
        ) {
          throw new PlayUrlResolutionError('UNSUPPORTED_PLAYER_TYPE');
        }
        return resolvePlayerUrl({
          playerType,
          pageProtocol: pageProtocol(),
          urls: playerUrls(source, info),
        });
      }

      async function stopSourceStream(source: StreamSource) {
        if (
          source.sourceType === 'channel' &&
          source.deviceIdentification &&
          source.channelIdentification
        ) {
          try {
            await playStop(source.deviceIdentification, source.channelIdentification);
          } catch (_error) {
            console.warn('[stopSourceStream] playStop failed');
          }
        }
        // Proxy/push: no explicit stop needed
      }

      async function stopCellStream(cell: GridCell) {
        if (cell.source) await stopSourceStream(cell.source);
      }

      interface PlayerIdentity {
        playUrl: string;
        playerType: PlayerType;
        playerToken: string;
      }

      interface TalkOwner {
        index: number;
        sourceKey: string;
      }

      const talkOwner = ref<TalkOwner | null>(null);

      function sourceKey(source: StreamSource): string {
        if (source.sourceType === 'channel') {
          return JSON.stringify([
            source.sourceType,
            source.deviceIdentification || '',
            source.channelIdentification || '',
          ]);
        }
        return JSON.stringify([
          source.sourceType,
          source.deviceIdentification || '',
          source.channelIdentification || '',
          source.proxyId || '',
          source.pushId || '',
          source.id || '',
          source.streamIdentification || '',
          source.appId || '',
        ]);
      }

      interface SourceReservation {
        cell: GridCell;
        token: number;
      }

      let sourceReservationSequence = 0;
      const sourceReservations = new Map<string, SourceReservation>();

      function reserveSource(source: StreamSource, cell: GridCell): SourceReservation | null {
        const expectedSourceKey = sourceKey(source);
        const occupiedByAnotherCell = cells.value.some(
          (candidate) =>
            candidate !== cell &&
            !!candidate.source &&
            sourceKey(candidate.source) === expectedSourceKey,
        );
        const existingReservation = sourceReservations.get(expectedSourceKey);
        if (occupiedByAnotherCell || (existingReservation && existingReservation.cell !== cell)) {
          return null;
        }
        const reservation = { cell, token: ++sourceReservationSequence };
        sourceReservations.set(expectedSourceKey, reservation);
        return reservation;
      }

      function releaseSourceReservation(source: StreamSource, reservation: SourceReservation) {
        const expectedSourceKey = sourceKey(source);
        if (sourceReservations.get(expectedSourceKey)?.token === reservation.token) {
          sourceReservations.delete(expectedSourceKey);
        }
      }

      function isCurrentCellLoad(
        cell: GridCell,
        loadGeneration: number,
        expectedSourceKey: string,
      ): boolean {
        return (
          cells.value[cell.index] === cell &&
          cell.loadGeneration === loadGeneration &&
          !!cell.source &&
          sourceKey(cell.source) === expectedSourceKey
        );
      }

      function isCurrentCellTransition(cell: GridCell, loadGeneration: number): boolean {
        return cells.value[cell.index] === cell && cell.loadGeneration === loadGeneration;
      }

      async function stopTalkForTransition(kind: 'channel' | 'playback'): Promise<void> {
        talkOwner.value = null;
        if (kind === 'channel') await talkChannelChanged();
        else await talkPlaybackInterrupted();
      }

      interface PendingTalkCleanup {
        ownerCell: GridCell;
        promise: Promise<void>;
      }

      let pendingTalkCleanup: PendingTalkCleanup | null = null;

      function exactTalkOwnerCell(): GridCell | null {
        const owner = talkOwner.value;
        if (!owner) return null;
        const cell = cells.value[owner.index];
        if (!cell?.source || sourceKey(cell.source) !== owner.sourceKey) return null;
        return cell;
      }

      function cellsInclude(cellsToCheck: GridCell[], target: GridCell): boolean {
        return cellsToCheck.some((cell) => cell === target);
      }

      function talkCleanupRequiredForCells(affectedCells: GridCell[]): boolean {
        if (pendingTalkCleanup && cellsInclude(affectedCells, pendingTalkCleanup.ownerCell)) {
          return true;
        }
        const ownerCell = exactTalkOwnerCell();
        return !!ownerCell && cellsInclude(affectedCells, ownerCell);
      }

      function stopTalkForAffectedCells(
        affectedCells: GridCell[],
        kind: 'channel' | 'playback',
      ): Promise<void> {
        if (pendingTalkCleanup && cellsInclude(affectedCells, pendingTalkCleanup.ownerCell)) {
          return pendingTalkCleanup.promise;
        }
        const ownerCell = exactTalkOwnerCell();
        if (!ownerCell || !cellsInclude(affectedCells, ownerCell)) return Promise.resolve();

        const operation = stopTalkForTransition(kind);
        let trackedOperation!: Promise<void>;
        trackedOperation = operation.finally(() => {
          if (pendingTalkCleanup?.promise === trackedOperation) pendingTalkCleanup = null;
        });
        pendingTalkCleanup = { ownerCell, promise: trackedOperation };
        return trackedOperation;
      }

      async function handleTalkStart(): Promise<void> {
        const cell = activeCell.value;
        if (!cell?.source || talkDisabledReason.value) {
          setTalkDisabledReason(talkDisabledReason.value);
          return;
        }
        const source = cell.source;
        if (!source.deviceIdentification || !source.channelIdentification) return;
        const owner: TalkOwner = { index: cell.index, sourceKey: sourceKey(source) };
        talkOwner.value = owner;
        await startTalk({
          deviceIdentification: source.deviceIdentification,
          channelIdentification: source.channelIdentification,
        });
        if (
          talkOwner.value?.index === owner.index &&
          talkOwner.value.sourceKey === owner.sourceKey &&
          !['requesting', 'talking'].includes(talkState.value)
        ) {
          talkOwner.value = null;
        }
      }

      async function handleTalkStop(): Promise<void> {
        talkOwner.value = null;
        await stopTalk();
      }

      function matchesCurrentPlayer(cell: GridCell, identity?: PlayerIdentity): boolean {
        return (
          !!identity &&
          identity.playUrl === cell.playUrl &&
          identity.playerType === globalPlayerType.value &&
          identity.playerToken === cell.playerToken
        );
      }

      function handleCellPlaying(index: number, identity: PlayerIdentity) {
        const cell = cells.value[index];
        if (
          cell?.status === 'playing' &&
          cell.transitionToken === 0 &&
          identity.playerType !== 'webrtc' &&
          matchesCurrentPlayer(cell, identity)
        ) {
          cell.mediaReady = true;
          cell.autoRetryCount = 0;
        }
      }

      function handleCellMediaReady(index: number, identity: PlayerIdentity) {
        const cell = cells.value[index];
        if (
          cell?.status === 'playing' &&
          cell.transitionToken === 0 &&
          matchesCurrentPlayer(cell, identity)
        ) {
          cell.mediaReady = true;
          // 真正播出画面才算恢复成功：清零计数，下一次故障重新获得完整的重连预算。
          // 不清零的话，一路长时间运行累积的历史故障会让它最终再也不自动恢复。
          cell.autoRetryCount = 0;
        }
      }

      async function handleCellMediaUnavailable(
        index: number,
        identity?: PlayerIdentity,
      ): Promise<void> {
        const cell = cells.value[index];
        if (!cell || (identity && !matchesCurrentPlayer(cell, identity))) return;
        cell.mediaReady = false;
        if (talkCleanupRequiredForCells([cell])) {
          await stopTalkForAffectedCells([cell], 'playback');
        }
      }

      async function handleCellPlayerChange(
        index: number,
        identity?: PlayerIdentity,
      ): Promise<void> {
        await handleCellMediaUnavailable(index, identity);
      }

      interface PlayerErrorSignal extends PlayerIdentity {
        error: unknown;
      }

      async function handleCellError(index: number, signal: PlayerErrorSignal): Promise<void> {
        const cell = cells.value[index];
        if (
          !cell?.source ||
          cell.status !== 'playing' ||
          cell.transitionToken !== 0 ||
          !matchesCurrentPlayer(cell, signal)
        ) {
          return;
        }
        const loadGeneration = cell.loadGeneration;
        const expectedSourceKey = sourceKey(cell.source);
        await handleCellMediaUnavailable(index, signal);
        if (
          !isCurrentCellLoad(cell, loadGeneration, expectedSourceKey) ||
          !matchesCurrentPlayer(cell, signal)
        ) {
          return;
        }
        // 先自动重连;预算用尽才落到需要用户介入的 error 状态。
        if (scheduleAutoRetry(index)) return;
        cell.status = 'error';
        cell.errorMsg = t('video.device.live.playFailed');
      }

      // ==================== Event Handlers ====================
      let cellSelectionGeneration = 0;
      async function handleCellSelect(index: number) {
        const targetCell = cells.value[index];
        const previousActiveCell = activeCell.value;
        if (!targetCell || !previousActiveCell || previousActiveCell === targetCell) return;

        const selectionGeneration = ++cellSelectionGeneration;
        const affectedCells = [previousActiveCell, targetCell];
        if (!talkCleanupRequiredForCells(affectedCells)) {
          activeIndex.value = index;
          return;
        }

        const transitionToken = beginCellTransition(affectedCells, false);
        try {
          await stopTalkForAffectedCells(affectedCells, 'channel');
          if (cellSelectionGeneration !== selectionGeneration) return;
          activeIndex.value = index;
        } finally {
          endCellTransition(affectedCells, transitionToken);
        }
      }

      async function handleCellDrop(index: number, source: StreamSource) {
        const cell = cells.value[index];
        if (!cell) return;

        const reservation = reserveSource(source, cell);
        if (!reservation) {
          createMessage.warning(t('video.device.live.grid.duplicateSource'));
          return;
        }

        const previousSource = cell.source ? { ...cell.source } : null;
        const expectedSourceKey = sourceKey(source);
        const sameSourceStarts = pendingStartsFor(cell, expectedSourceKey);
        const transitionGeneration = cell.loadGeneration + 1;
        const transitionToken = beginCellTransition([cell]);
        cell.loadGeneration = transitionGeneration;
        try {
          await stopTalkForAffectedCells([cell], 'channel');
          if (!isCurrentCellTransition(cell, transitionGeneration)) return;

          // The backend stop key has no attempt token. Before starting the same key again,
          // let every invalidated attempt finish its tuple-key cleanup.
          if (sameSourceStarts.length) {
            await Promise.allSettled(sameSourceStarts);
            if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          }

          // If cell already has a stream, stop it first
          if (previousSource) {
            await stopSourceStream(previousSource);
            if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          }

          // Start new stream
          const ownerCell = exactTalkOwnerCell() || pendingTalkCleanup?.ownerCell;
          if (!ownerCell || ownerCell === cell) activeIndex.value = index;
          await startStream(cell, source);
        } finally {
          endCellTransition([cell], transitionToken);
          releaseSourceReservation(source, reservation);
        }
      }

      async function handleCellSwap(toIndex: number, fromIndex: number) {
        const cellA = cells.value[fromIndex];
        const cellB = cells.value[toIndex];
        if (!cellA || !cellB || fromIndex === toIndex) return;
        const generationA = cellA.loadGeneration;
        const generationB = cellB.loadGeneration;
        const transitionToken = beginCellTransition([cellA, cellB]);

        try {
          await stopTalkForAffectedCells([cellA, cellB], 'channel');
          if (
            !isCurrentCellTransition(cellA, generationA) ||
            !isCurrentCellTransition(cellB, generationB) ||
            cellA.transitionToken !== transitionToken ||
            cellB.transitionToken !== transitionToken
          ) {
            return;
          }

          // Move the cell objects so an in-flight response stays attached to its exact source.
          if (cellA.source) renewPlayerToken(cellA, cellA.source);
          if (cellB.source) renewPlayerToken(cellB, cellB.source);
          cells.value[fromIndex] = cellB;
          cells.value[toIndex] = cellA;
          cellA.index = toIndex;
          cellB.index = fromIndex;
        } finally {
          endCellTransition([cellA, cellB], transitionToken);
        }
      }

      async function handleCellClose(index: number) {
        const cell = cells.value[index];
        if (!cell || !cell.source) return;
        // 用户主动关闭:不是异常,不该再自动拉起。
        resetAutoRetry(index);

        const source = { ...cell.source };
        const transitionGeneration = cell.loadGeneration + 1;
        const transitionToken = beginCellTransition([cell]);
        cell.loadGeneration = transitionGeneration;
        try {
          await stopTalkForAffectedCells([cell], 'channel');
          if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          await stopSourceStream(source);
          if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          // Reset cell
          Object.assign(cell, createEmptyCell(index, transitionGeneration));
        } finally {
          endCellTransition([cell], transitionToken);
        }
      }

      // ==================== 自动重连 ====================
      /**
       * 播放器异常后先自动重连,重连预算用尽才落到需要用户点"重试"的 error 状态。
       *
       * <p>流已经拉到这个窗口、用户也没有主动停止,那么网络抖动、ZLM 短暂重启、
       * 设备重连这类异常都应当自己恢复 —— 让用户盯着一个"播放失败"去手点,
       * 在多路大屏场景下尤其不合理。
       *
       * <p>退避是必需的:后端不可用时若按固定短间隔重试,几路窗口会一起打满请求。
       */
      const AUTO_RETRY_MAX = 5;
      const AUTO_RETRY_BACKOFF_MS = [1000, 2000, 5000, 10_000, 20_000];
      /** 定时器句柄不需要响应式,放在组件作用域的 Map 里,避免混进 cell 的渲染依赖。 */
      const autoRetryTimers = new Map<number, ReturnType<typeof setTimeout>>();

      function cancelAutoRetry(index: number) {
        deferredRetryIndexes.delete(index);
        const timer = autoRetryTimers.get(index);
        if (timer) {
          clearTimeout(timer);
          autoRetryTimers.delete(index);
        }
      }

      function resetAutoRetry(index: number) {
        cancelAutoRetry(index);
        const cell = cells.value[index];
        if (cell) cell.autoRetryCount = 0;
      }

      /**
       * 页面不可见时挂起重连。
       *
       * <p>浏览器会为省电主动暂停后台标签页里的视频(控制台可见
       * "The play() request was interrupted because video was paused to save power"),
       * 这会被播放器报成错误。此时重连只会被继续暂停,白白消耗流量和后端点播资源;
       * 但又不能就此放弃 —— 用户切回来时必须有画面。
       *
       * <p>做法是记下"欠着一次重连"，等页面重新可见时立即补上。
       */
      const deferredRetryIndexes = new Set<number>();

      function scheduleAutoRetry(index: number) {
        const cell = cells.value[index];
        if (!cell?.source) return false;
        if (cell.autoRetryCount >= AUTO_RETRY_MAX) return false;

        if (document.visibilityState === 'hidden') {
          // 后台重连必然再次被浏览器暂停,先挂起,可见时立刻补一次。
          // 计数不递增：这一次不算在重连预算里，否则用户切回来时预算已被后台空转耗尽。
          deferredRetryIndexes.add(index);
          cell.status = 'reconnecting';
          cell.errorMsg = t('video.device.live.reconnecting');
          return true;
        }

        cancelAutoRetry(index);
        const attempt = cell.autoRetryCount + 1;
        cell.autoRetryCount = attempt;
        cell.status = 'reconnecting';
        cell.errorMsg = t('video.device.live.reconnectingWithCount', {
          current: attempt,
          total: AUTO_RETRY_MAX,
        });

        // 用发起时的来源和代次做栅栏:等待期间用户换源/清空/手动重试后,
        // 这次回调必须原样丢弃,否则会把新内容打断或把已停的窗口重新拉起。
        const scheduledSourceKey = sourceKey(cell.source);
        const scheduledGeneration = cell.loadGeneration;
        const delay = AUTO_RETRY_BACKOFF_MS[attempt - 1] ?? AUTO_RETRY_BACKOFF_MS.at(-1)!;

        autoRetryTimers.set(
          index,
          setTimeout(() => {
            autoRetryTimers.delete(index);
            const current = cells.value[index];
            if (
              !current?.source ||
              current.status !== 'reconnecting' ||
              current.loadGeneration !== scheduledGeneration ||
              sourceKey(current.source) !== scheduledSourceKey
            ) {
              return;
            }
            void restartCell(index);
          }, delay),
        );
        return true;
      }

      async function handleCellRetry(index: number) {
        // 用户主动重试:重新给满重连预算,不受此前自动重连次数拖累。
        resetAutoRetry(index);
        await restartCell(index);
      }

      async function restartCell(index: number) {
        const cell = cells.value[index];
        if (!cell?.source) return;
        const source = { ...cell.source };
        const transitionGeneration = cell.loadGeneration + 1;
        const transitionToken = beginCellTransition([cell]);
        cell.loadGeneration = transitionGeneration;
        try {
          await stopTalkForAffectedCells([cell], 'channel');
          if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          const sameSourceStarts = pendingStartsFor(cell, sourceKey(source));
          if (sameSourceStarts.length) {
            await Promise.allSettled(sameSourceStarts);
            if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          }
          await stopSourceStream(source);
          if (!isCurrentCellTransition(cell, transitionGeneration)) return;
          await startStream(cell, source);
        } finally {
          endCellTransition([cell], transitionToken);
        }
      }

      async function handleClearAll() {
        cells.value.forEach((cell) => resetAutoRetry(cell.index));
        createConfirm({
          iconType: 'warning',
          content: t('video.device.live.grid.confirmClearAll'),
          onOk: async () => {
            const transitions = cells.value.map((cell) => {
              const loadGeneration = cell.loadGeneration + 1;
              cell.loadGeneration = loadGeneration;
              return {
                cell,
                loadGeneration,
                source: cell.source ? { ...cell.source } : null,
              };
            });
            const affectedCells = transitions
              .filter(({ source }) => source)
              .map(({ cell }) => cell);
            const transitionToken = beginCellTransition(affectedCells);
            try {
              await stopTalkForAffectedCells(affectedCells, 'channel');
              for (const { cell, loadGeneration, source } of transitions) {
                if (!source || !isCurrentCellTransition(cell, loadGeneration)) continue;
                await stopSourceStream(source);
                if (!isCurrentCellTransition(cell, loadGeneration)) continue;
                Object.assign(cell, createEmptyCell(cell.index, loadGeneration));
              }
            } finally {
              endCellTransition(affectedCells, transitionToken);
            }
          },
        });
      }

      async function handleCloseActiveCell() {
        await handleCellClose(activeIndex.value);
      }

      function handleSnapshot() {
        const cellComp = cellRefs[activeIndex.value];
        if (cellComp?.snapshot) {
          cellComp.snapshot();
          createMessage.success(t('video.device.live.snapshot'));
        } else {
          createMessage.warning(t('video.device.live.noStream'));
        }
      }

      function handleCellFullscreen() {
        // Use the grid ref to go fullscreen on the active cell
        const cellEls = gridRef.value?.querySelectorAll('.video-cell');
        if (cellEls?.[activeIndex.value]) {
          const el = cellEls[activeIndex.value] as HTMLElement;
          if (el.requestFullscreen) {
            el.requestFullscreen();
          }
        }
      }

      // ==================== Stream URL Modal ====================
      const urlModalInfo = ref<any>(null);
      const urlModalUrls = computed(() => {
        const info = urlModalInfo.value;
        if (!info) return {};
        const map: Record<string, string> = {};
        // PlayResultVO format
        if (info.flv?.url) map['HTTP-FLV'] = info.flv.url;
        if (info.wsFlv?.url) map['WS-FLV'] = info.wsFlv.url;
        if (info.hls?.url) map['HLS'] = info.hls.url;
        if (info.rtmp?.url) map['RTMP'] = info.rtmp.url;
        if (info.rtsp?.url) map['RTSP'] = info.rtsp.url;
        if (info.rtc?.url) map['WebRTC'] = info.rtc.url;
        if (info.fmp4?.url) map['FMP4'] = info.fmp4.url;
        // PlayUrlResultVO format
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

      function handleShowUrls(index: number) {
        const cell = cells.value[index];
        if (cell?.streamInfo) {
          urlModalInfo.value = cell.streamInfo;
          openUrlModal(true);
        }
      }

      // ==================== Click to play from SourceTree ====================
      function handlePlaySource(source: StreamSource) {
        // Find the first empty cell, or the active cell
        let targetIndex = cells.value.findIndex((c) => !c.source);
        if (targetIndex === -1) {
          // No empty cell, use active cell
          targetIndex = activeIndex.value;
        }
        handleCellDrop(targetIndex, source);
      }

      // ==================== Double-click Maximize ====================
      async function handleCellDblClick(index: number) {
        await requestMaximizedIndex(maximizedIndex.value === index ? null : index);
      }

      // ==================== Auto-Fill ====================
      async function handleAutoFill() {
        autoFilling.value = true;
        try {
          // Load online channels
          const result = await channelPage({
            model: { onlineStatus: true },
            size: 100,
            current: 1,
          } as any);
          const channels = result?.records || [];
          if (channels.length === 0) {
            createMessage.warning(t('video.device.live.grid.noOnlineChannel'));
            return;
          }

          let filledCount = 0;
          let channelIdx = 0;
          for (const cell of cells.value) {
            if (!cell.source && channelIdx < channels.length) {
              const ch = channels[channelIdx++];
              const source: StreamSource = {
                sourceType: 'channel',
                deviceIdentification: ch.deviceIdentification,
                channelIdentification: ch.channelIdentification,
                channelName: ch.channelName,
                hasAudio: ch.hasAudio,
                ptzCapability: ch.ptzCapability,
                talkCapability: ch.talkCapability,
                accessProtocol: ch.accessProtocol,
              };
              // Start stream (fire and forget for parallel loading)
              void handleCellDrop(cell.index, source);
              filledCount++;
            }
          }

          if (filledCount > 0) {
            createMessage.success(
              t('video.device.live.grid.autoFilled').replace('{count}', String(filledCount)),
            );
          } else {
            createMessage.info(t('video.device.live.grid.noOnlineChannel'));
          }
        } catch (e: any) {
          console.warn('Auto fill error:', e);
          createMessage.error(e?.message || 'Auto fill failed');
        } finally {
          autoFilling.value = false;
        }
      }

      // ==================== Keyboard Shortcuts ====================
      function onKeyDown(e: KeyboardEvent) {
        const cols = gridCols.value;
        const total = cells.value.length;

        switch (e.key) {
          case 'ArrowLeft':
            e.preventDefault();
            void handleCellSelect(Math.max(0, activeIndex.value - 1));
            break;
          case 'ArrowRight':
            e.preventDefault();
            void handleCellSelect(Math.min(total - 1, activeIndex.value + 1));
            break;
          case 'ArrowUp':
            e.preventDefault();
            void handleCellSelect(Math.max(0, activeIndex.value - cols));
            break;
          case 'ArrowDown':
            e.preventDefault();
            void handleCellSelect(Math.min(total - 1, activeIndex.value + cols));
            break;
          case 'Enter':
            e.preventDefault();
            void handleCellDblClick(activeIndex.value);
            break;
          case 'Delete':
          case 'Backspace':
            e.preventDefault();
            handleCellClose(activeIndex.value);
            break;
          case 'Escape':
            e.preventDefault();
            if (maximizedIndex.value !== null) {
              resetMaximizedIndex();
            } else if (isFullscreen.value) {
              document.exitFullscreen?.();
            }
            break;
          case '1':
            if (!e.ctrlKey && !e.metaKey) {
              e.preventDefault();
              currentLayout.value = 1;
            }
            break;
          case '2':
            if (!e.ctrlKey && !e.metaKey) {
              e.preventDefault();
              currentLayout.value = 4;
            }
            break;
          case '3':
            if (!e.ctrlKey && !e.metaKey) {
              e.preventDefault();
              currentLayout.value = 9;
            }
            break;
          case '4':
            if (!e.ctrlKey && !e.metaKey) {
              e.preventDefault();
              currentLayout.value = 16;
            }
            break;
        }
      }

      // Focus the grid on mount for keyboard events
      onMounted(() => {
        setTimeout(() => {
          gridRef.value?.focus({ preventScroll: true });
        }, 300);
      });

      // ==================== Fullscreen ====================
      function toggleFullscreen() {
        const el = document.querySelector('.live-monitor') as HTMLElement;
        if (!el) return;
        if (!document.fullscreenElement) {
          el.requestFullscreen?.();
          isFullscreen.value = true;
        } else {
          document.exitFullscreen?.();
          isFullscreen.value = false;
        }
      }

      // Listen for fullscreen change
      function onFullscreenChange() {
        isFullscreen.value = !!document.fullscreenElement;
      }
      document.addEventListener('fullscreenchange', onFullscreenChange);

      // ==================== Player Type Change ====================
      let playerChangeGeneration = 0;

      function collectPlayerResolutions(nextPlayerType: PlayerType) {
        const resolutions: Array<{
          cell: GridCell;
          url: string;
          loadGeneration: number;
          sourceKey: string;
        }> = [];
        for (const cell of cells.value) {
          if (!cell.source || !cell.streamInfo) continue;
          resolutions.push({
            cell,
            url: resolveCellPlayUrl(cell.source, cell.streamInfo, nextPlayerType),
            loadGeneration: cell.loadGeneration,
            sourceKey: sourceKey(cell.source),
          });
        }
        return resolutions;
      }

      async function changeGlobalPlayerType(nextPlayerType: PlayerType): Promise<boolean> {
        const changeGeneration = playerChangeGeneration + 1;
        playerChangeGeneration = changeGeneration;
        if (nextPlayerType === globalPlayerType.value) return true;
        if (nextPlayerType === 'native') return false;
        if (nextPlayerType === 'webrtc' && webrtcDisabled.value) {
          createMessage.warning(t('video.device.live.webrtc.disabled'));
          return false;
        }

        try {
          collectPlayerResolutions(nextPlayerType);
        } catch (_error) {
          createMessage.warning(t('video.device.live.noStream'));
          return false;
        }

        const affectedCells = cells.value.filter((cell) => cell.source);
        const transitionToken = beginCellTransition(affectedCells);
        try {
          await stopTalkForAffectedCells(affectedCells, 'playback');
          if (playerChangeGeneration !== changeGeneration) return false;

          let resolutions: ReturnType<typeof collectPlayerResolutions>;
          try {
            resolutions = collectPlayerResolutions(nextPlayerType);
          } catch (_error) {
            createMessage.warning(t('video.device.live.noStream'));
            return false;
          }

          globalPlayerType.value = nextPlayerType;
          for (const { cell, url, loadGeneration, sourceKey: expectedSourceKey } of resolutions) {
            if (!isCurrentCellLoad(cell, loadGeneration, expectedSourceKey)) continue;
            if (cell.source) renewPlayerToken(cell, cell.source);
            cell.playUrl = url;
            cell.status = 'playing';
            cell.errorMsg = '';
          }
          return true;
        } finally {
          endCellTransition(affectedCells, transitionToken);
        }
      }

      async function onGlobalPlayerChange(nextPlayerType: PlayerType): Promise<void> {
        await changeGlobalPlayerType(nextPlayerType);
      }

      // ==================== Cleanup ====================
      async function cleanupBeforeUnmount(): Promise<void> {
        const occupiedSources = cells.value
          .filter((cell) => cell.source)
          .map((cell) => ({ ...cell.source! }));
        for (const cell of cells.value) cell.loadGeneration += 1;
        await disposeTalk();
        await Promise.allSettled(occupiedSources.map((source) => stopSourceStream(source)));
      }

      function handleVisibilityChange() {
        if (document.visibilityState !== 'visible' || deferredRetryIndexes.size === 0) return;
        const pending = [...deferredRetryIndexes];
        deferredRetryIndexes.clear();
        // 切回前台立刻恢复,不再走退避 —— 用户已经在看着这块屏幕了。
        pending.forEach((index) => {
          const cell = cells.value[index];
          if (cell?.source && cell.status === 'reconnecting') {
            void restartCell(index);
          }
        });
      }

      onMounted(() => {
        document.addEventListener('visibilitychange', handleVisibilityChange);
      });

      onBeforeUnmount(() => {
        document.removeEventListener('visibilitychange', handleVisibilityChange);
        deferredRetryIndexes.clear();
        autoRetryTimers.forEach((timer) => clearTimeout(timer));
        autoRetryTimers.clear();
        document.removeEventListener('fullscreenchange', onFullscreenChange);
        void cleanupBeforeUnmount();
      });

      return {
        t,
        // Layout
        currentLayout,
        leftCollapsed,
        rightCollapsed,
        isFullscreen,
        gridRef,
        cellRefs,
        gridCols,
        gridLayoutClass,
        cellCount,
        globalPlayerType,
        activeIndex,
        playerTypeOptions,
        webrtcDisabled,
        showShortcutHelp,
        maximizedIndex,
        autoFilling,
        visibleCells,
        // Cells
        cells,
        activeCell,
        playingCount,
        talkState,
        talkElapsed,
        talkError,
        talkAudioInputs,
        selectedTalkAudioInputId,
        talkDisabledReason,
        selectTalkAudioInput,
        // Handlers
        handleCellSelect,
        handleCellDrop,
        handleCellSwap,
        handleCellClose,
        handleCellRetry,
        handleCellPlaying,
        handleCellMediaReady,
        handleCellMediaUnavailable,
        handleCellPlayerChange,
        handleCellError,
        handleClearAll,
        handleCloseActiveCell,
        handleSnapshot,
        handleCellFullscreen,
        handleShowUrls,
        handlePlaySource,
        handleCellDblClick,
        handleAutoFill,
        onKeyDown,
        toggleFullscreen,
        onGlobalPlayerChange,
        handleTalkStart,
        handleTalkStop,
        // URL Modal
        registerUrlModal,
        urlModalInfo,
        urlModalUrls,
      };
    },
  });
</script>

<style lang="less" scoped>
  @primary: #5d87ff;
  @success: #13deb9;
  @warning: #ffae1f;
  @danger: #fa896b;
  @purple: #7c5cfc;
  @shadow-card: 0 2px 12px rgba(0, 0, 0, 0.04);

  .live-monitor {
    display: flex;
    height: calc(100vh - 78px);
    gap: 0;
    background: #f5f7fa;
    overflow: hidden;

    // ==================== Left Panel ====================
    &__left {
      position: relative;
      width: 280px;
      min-width: 280px;
      display: flex;
      transition: all 0.3s ease;
      z-index: 10;

      &--collapsed {
        width: 0;
        min-width: 0;

        .live-monitor__left-content {
          opacity: 0;
          pointer-events: none;
        }
      }

      &-content {
        flex: 1;
        overflow: hidden;
        padding: 8px 0 8px 8px;
        transition: opacity 0.2s;
      }

      &-toggle {
        position: absolute;
        right: -14px;
        top: 50%;
        transform: translateY(-50%);
        width: 14px;
        height: 48px;
        background: #fff;
        border-radius: 0 8px 8px 0;
        display: flex;
        align-items: center;
        justify-content: center;
        cursor: pointer;
        box-shadow: 2px 0 8px rgba(0, 0, 0, 0.06);
        z-index: 11;
        color: #8c97a5;

        &:hover {
          color: @primary;
          background: #f0f4ff;
        }
      }
    }

    // ==================== Center Panel ====================
    &__center {
      flex: 1;
      display: flex;
      flex-direction: column;
      padding: 8px;
      min-width: 0;
    }

    &__toolbar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 8px 12px;
      background: #fff;
      border-radius: 10px;
      box-shadow: @shadow-card;
      margin-bottom: 8px;
      flex-shrink: 0;

      &-left {
        display: flex;
        align-items: center;
        gap: 10px;
      }

      &-title {
        display: flex;
        align-items: center;
        gap: 6px;
        font-size: 14px;
        font-weight: 600;
        color: #2a3547;
      }

      &-right {
        display: flex;
        align-items: center;
        gap: 8px;
      }
    }

    &__layout-switch {
      :deep(.ant-radio-button-wrapper) {
        padding: 0 8px;

        &-checked {
          background: @primary;
          border-color: @primary;
        }
      }
    }

    &__shortcut-help {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 6px 14px;
      background: fade(@primary, 8%);
      border: 1px solid fade(@primary, 15%);
      border-radius: 8px;
      margin-bottom: 6px;
      flex-shrink: 0;

      &-content {
        display: flex;
        align-items: center;
        gap: 16px;
        flex-wrap: wrap;
        font-size: 12px;
        color: #5a6a85;

        kbd {
          display: inline-block;
          padding: 1px 5px;
          font-size: 11px;
          font-family: monospace;
          color: @primary;
          background: #fff;
          border: 1px solid fade(@primary, 20%);
          border-radius: 3px;
          margin: 0 2px;
        }
      }
    }

    &__shortcut-close {
      cursor: pointer;
      color: #8c97a5;

      &:hover {
        color: @danger;
      }
    }

    &__grid {
      flex: 1;
      display: grid;
      gap: 4px;
      border-radius: 10px;
      overflow: hidden;
      min-height: 0;
      outline: none;

      &--layout-1 {
        grid-template-columns: 1fr;
        grid-template-rows: 1fr;
      }

      &--layout-2 {
        grid-template-columns: repeat(2, 1fr);
        grid-template-rows: repeat(2, 1fr);
      }

      &--layout-3 {
        grid-template-columns: repeat(3, 1fr);
        grid-template-rows: repeat(3, 1fr);
      }

      &--layout-4 {
        grid-template-columns: repeat(4, 1fr);
        grid-template-rows: repeat(4, 1fr);
      }

      // 不规则布局 3-1: 左1大 + 右2小
      &--layout-3-1 {
        grid-template-columns: 2fr 1fr;
        grid-template-rows: 1fr 1fr;

        .video-cell:first-child {
          grid-row: 1 / 3;
        }
      }

      // 不规则布局 4-1: 左1大 + 右3小
      &--layout-4-1 {
        grid-template-columns: 2fr 1fr;
        grid-template-rows: 1fr 1fr 1fr;

        .video-cell:first-child {
          grid-row: 1 / 4;
        }
      }

      &--maximized {
        grid-template-columns: 1fr !important;
        grid-template-rows: 1fr !important;
      }
    }

    // ==================== Right Panel ====================
    &__right {
      position: relative;
      width: 280px;
      min-width: 280px;
      display: flex;
      transition: all 0.3s ease;
      z-index: 10;

      &--collapsed {
        width: 0;
        min-width: 0;

        .live-monitor__right-content {
          opacity: 0;
          pointer-events: none;
        }
      }

      &-content {
        flex: 1;
        overflow: hidden;
        padding: 8px 8px 8px 0;
        transition: opacity 0.2s;
      }

      &-toggle {
        position: absolute;
        left: -14px;
        top: 50%;
        transform: translateY(-50%);
        width: 14px;
        height: 48px;
        background: #fff;
        border-radius: 8px 0 0 8px;
        display: flex;
        align-items: center;
        justify-content: center;
        cursor: pointer;
        box-shadow: -2px 0 8px rgba(0, 0, 0, 0.06);
        z-index: 11;
        color: #8c97a5;

        &:hover {
          color: @primary;
          background: #f0f4ff;
        }
      }
    }
  }

  // ==================== Fullscreen Mode ====================
  .live-monitor:fullscreen {
    background: #0a0e17;

    .live-monitor__toolbar {
      background: rgba(255, 255, 255, 0.05);
      border: 1px solid rgba(255, 255, 255, 0.1);

      .live-monitor__toolbar-title {
        color: #fff;
      }
    }

    .live-monitor__left,
    .live-monitor__right {
      &-toggle {
        background: rgba(255, 255, 255, 0.1);
        color: rgba(255, 255, 255, 0.6);

        &:hover {
          background: rgba(255, 255, 255, 0.2);
          color: #fff;
        }
      }
    }
  }

  .url-modal {
    max-height: 400px;
    overflow-y: auto;
  }
</style>
