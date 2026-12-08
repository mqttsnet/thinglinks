import { flushPromises, mount } from '@vue/test-utils';
import dayjs from 'dayjs';
import PlaybackPage from '/@/views/video/record/playback/index.vue';

const mockPlaybackStart = jest.fn();
const mockPlaybackStop = jest.fn();
const mockPlaybackPause = jest.fn();
const mockPlaybackResume = jest.fn();
const mockPlaybackSpeed = jest.fn();
const mockPlaybackSeek = jest.fn();
const mockListByDate = jest.fn();
const mockGetFilePlayUrl = jest.fn();
const mockGetDownloadUrl = jest.fn();
const mockPlayerDestroy = jest.fn();
const mockPlayerPlay = jest.fn();
const mockPlayerPause = jest.fn();
const mockMessageError = jest.fn();
const mockMessageInfo = jest.fn();
const mockMessageSuccess = jest.fn();
const mockDeviceCapability = jest.fn();
const mockDownloadStart = jest.fn();
const mockDownloadStop = jest.fn();
const mockPlayerEventBridges: Array<{
  play: () => void;
  pause: () => void;
  error: (error?: unknown) => void;
}> = [];

/**
 * 本用例文件里所有未 settle 的 Deferred，afterEach 负责排空。
 *
 * playbackSessionCoordinator 的 tupleTails 是模块级 Map（有意如此，好让替换后的
 * 组件实例接上前一条 tail）。这些用例共用同一个 device-1/channel-1 元组，只要有
 * 用例结束时还挂着未 settle 的操作，那条 tail 就永远不落地，后面所有同元组操作
 * 都会被永久排队——表现为 pause/stop 零调用、result 为 null。
 */
const pendingDeferreds: Array<{ settle: () => void }> = [];

class Deferred<T> {
  readonly promise: Promise<T>;
  private resolvePromise!: (value: T) => void;
  private rejectPromise!: (reason?: unknown) => void;
  private settled = false;

  constructor() {
    this.promise = new Promise<T>((resolve, reject) => {
      this.resolvePromise = resolve;
      this.rejectPromise = reject;
    });
    // 避免 afterEach 排空时触发 unhandled rejection
    this.promise.catch(() => undefined);
    pendingDeferreds.push({
      settle: () => {
        if (!this.settled) this.rejectPromise(new Error('drained by afterEach'));
      },
    });
  }

  resolve(value: T) {
    this.settled = true;
    this.resolvePromise(value);
  }

  reject(reason?: unknown) {
    this.settled = true;
    this.rejectPromise(reason);
  }
}

function deviceResult(
  channelIdentification = 'channel-1',
  overrides: Record<string, unknown> = {},
) {
  const stream = `stream-${channelIdentification}`;
  return {
    deviceIdentification: 'device-1',
    channelIdentification,
    app: 'rtp',
    stream,
    mediaServerIp: '192.0.2.10',
    startTime: '2026-08-30 00:00:00',
    endTime: '2026-08-30 23:59:59',
    callId: `call-${channelIdentification}`,
    rtc: {
      url: `http://media.example.test/index/api/webrtc?app=rtp&stream=${stream}&token=x%2By`,
    },
    wsFlv: { url: `ws://media.example.test/rtp/${stream}.live.flv?token=x%2By` },
    ...overrides,
  };
}

// 设备回放有能力位闸门：loadDeviceRecords 在 devicePlaybackSupported 为 false 时
// 直接早退，不会去起播。不 mock 这个接口就会真发请求，能力位保持保守默认 false。
// 倍速回看走国标 DOWNLOAD 会话，起播/停止都是另一组端点
jest.mock('/@/api/video/stream/download', () => ({
  downloadStart: (...args: unknown[]) => mockDownloadStart(...args),
  downloadStop: (...args: unknown[]) => mockDownloadStop(...args),
}));

jest.mock('/@/api/video/device/info', () => ({
  capability: (...args: unknown[]) => mockDeviceCapability(...args),
}));

jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
  // 真实模块同时导出具名的 t，router/routes/basic.ts 在模块作用域直接调它
  t: (key: string) => key,
}));

jest.mock('/@/hooks/web/useMessage', () => ({
  useMessage: () => ({
    createMessage: {
      // 包一层再转发。checkStatus.ts 在模块作用域就调用 useMessage()，而
      // jest.mock 会被提升到下面那几个 const 之前，直接引用会踩 TDZ；
      // 转发让取值推迟到用例真正调用的时候。
      error: (...args: unknown[]) => mockMessageError(...args),
      info: (...args: unknown[]) => mockMessageInfo(...args),
      success: (...args: unknown[]) => mockMessageSuccess(...args),
    },
  }),
}));

jest.mock('/@/components/Page', () => ({
  PageWrapper: { name: 'PageWrapper', template: '<main><slot /></main>' },
}));

jest.mock('ant-design-vue', () => ({
  Card: {
    name: 'Card',
    template: '<section><slot name="title" /><slot /></section>',
  },
  Tag: { name: 'Tag', template: '<span><slot /></span>' },
  Empty: { PRESENTED_IMAGE_SIMPLE: 'simple' },
}));

jest.mock('@ant-design/icons-vue', () => ({
  CalendarOutlined: { template: '<i />' },
  SwitcherOutlined: { template: '<i />' },
  VideoCameraOutlined: { template: '<i />' },
  PlaySquareOutlined: { template: '<i />' },
}));

jest.mock('/@/components/video/player', () => ({
  VideoPlayer: {
    name: 'VideoPlayer',
    props: ['url', 'playerType'],
    setup(
      _props: unknown,
      {
        attrs,
        expose,
      }: {
        attrs: Record<string, unknown>;
        expose: (value: Record<string, unknown>) => void;
      },
    ) {
      const playListener = attrs.onPlay as (() => void) | undefined;
      const pauseListener = attrs.onPause as (() => void) | undefined;
      const errorListener = attrs.onError as ((error?: unknown) => void) | undefined;
      mockPlayerEventBridges.push({
        play: () => playListener?.(),
        pause: () => pauseListener?.(),
        error: (error?: unknown) => errorListener?.(error),
      });
      expose({
        destroy: mockPlayerDestroy,
        play: mockPlayerPlay,
        pause: mockPlayerPause,
        fullscreen: jest.fn(),
        screenshot: jest.fn(),
      });
      return {};
    },
    template: '<div class="video-player-stub" />',
  },
}));

jest.mock('/@/api/video/record/file', () => ({
  listByDate: (...args: unknown[]) => mockListByDate(...args),
  getPlayUrl: (...args: unknown[]) => mockGetFilePlayUrl(...args),
  getDownloadUrl: (...args: unknown[]) => mockGetDownloadUrl(...args),
}));

jest.mock('/@/api/video/stream/playback', () => ({
  playbackStart: (...args: unknown[]) => mockPlaybackStart(...args),
  playbackStop: (...args: unknown[]) => mockPlaybackStop(...args),
  playbackPause: (...args: unknown[]) => mockPlaybackPause(...args),
  playbackResume: (...args: unknown[]) => mockPlaybackResume(...args),
  playbackSpeed: (...args: unknown[]) => mockPlaybackSpeed(...args),
  playbackSeek: (...args: unknown[]) => mockPlaybackSeek(...args),
}));

jest.mock('/@/views/video/record/playback/components/ChannelSelector.vue', () => ({
  __esModule: true,
  default: { name: 'ChannelSelector', template: '<div />' },
}));

jest.mock('/@/views/video/record/playback/components/RecordFileList.vue', () => ({
  __esModule: true,
  default: { name: 'RecordFileList', template: '<div />' },
}));

jest.mock('/@/views/video/record/playback/components/RecordTimeline.vue', () => ({
  __esModule: true,
  default: { name: 'RecordTimeline', template: '<div />' },
}));

jest.mock('/@/views/video/record/playback/components/PlaybackControls.vue', () => ({
  __esModule: true,
  default: { name: 'PlaybackControls', template: '<div />' },
}));

describe('playback page mode integration', () => {
  beforeEach(() => {
    localStorage.clear();
    mockPlaybackStart.mockReset().mockResolvedValue(deviceResult());
    mockPlaybackStop.mockReset().mockResolvedValue(true);
    mockPlaybackPause.mockReset().mockResolvedValue(true);
    mockPlaybackResume.mockReset().mockResolvedValue(true);
    mockPlaybackSpeed.mockReset().mockResolvedValue(true);
    mockPlaybackSeek.mockReset().mockResolvedValue(true);
    mockListByDate.mockReset().mockResolvedValue([]);
    mockGetFilePlayUrl.mockReset();
    mockGetDownloadUrl.mockReset();
    mockPlayerDestroy.mockReset();
    mockPlayerPlay.mockReset();
    mockPlayerPause.mockReset();
    mockMessageError.mockReset();
    mockMessageInfo.mockReset();
    mockMessageSuccess.mockReset();
    mockDownloadStart.mockReset().mockResolvedValue(deviceResult());
    mockDownloadStop.mockReset().mockResolvedValue(true);
    mockDeviceCapability.mockReset().mockResolvedValue({
      playback: true,
      deviceRecordSearch: false,
    });
    mockPlayerEventBridges.length = 0;
  });

  afterEach(async () => {
    // 排空协调器：见 pendingDeferreds 的注释
    while (pendingDeferreds.length) pendingDeferreds.pop()?.settle();
    await flushPromises();
  });

  /**
   * 直接把页面推到「设备回放」状态。
   *
   * 这些用例刻意不走 handleChannelSelect——它会多打一次 stop/load，破坏此处的
   * 调用次数与时序断言。代价是要手动补两件它顺带做的事：
   *   1. devicePlaybackSupported：组件只在 handleChannelSelect 里刷新能力位，
   *      默认 false 会让 loadDeviceRecords 直接早退，设备回放根本起不来；
   *   2. handlePlaybackTypeChange：模式单选框是 v-model + @change 两件事，
   *      只改 v-model 会让 preferredPlaybackType 停在 'cloud'，
   *      随后 refreshDeviceCapability 会把模式又扳回去。
   */
  function enterDeviceMode(
    page: any,
    deviceIdentification = 'device-1',
    channelIdentification = 'channel-1',
  ) {
    page.selectedChannel = { deviceIdentification, channelIdentification };
    page.devicePlaybackSupported = true;
    page.playbackType = 'device';
    page.handlePlaybackTypeChange();
  }

  function mountPage() {
    return mount(PlaybackPage, {
      global: {
        stubs: {
          ADatePicker: true,
          ARadioGroup: true,
          ARadioButton: true,
          ASelect: { props: ['value', 'options'], template: '<div class="player-select" />' },
        },
      },
    });
  }

  it('offers WebRTC only for the active device result and destroys it before cloud-file mode', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    expect(page.playerTypeOptions.map((option: { value: string }) => option.value)).toContain(
      'webrtc',
    );
    await page.handleSeekForward();
    expect(mockPlaybackSeek).toHaveBeenCalledWith('device-1', 'channel-1', 30);
    expect(page.recordFiles).toEqual([]);
    page.handlePlayerTypeChange('webrtc');
    await flushPromises();
    const devicePlayer = wrapper.findComponent({ name: 'VideoPlayer' });
    const destroy = devicePlayer.vm.destroy as jest.Mock;

    page.playbackType = 'cloud';
    await flushPromises();

    expect(destroy).toHaveBeenCalledTimes(1);
    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.currentPlayerType).toBe('jessibuca');
    expect(page.playerTypeOptions.map((option: { value: string }) => option.value)).not.toContain(
      'webrtc',
    );
    wrapper.unmount();
  });

  it('recovers a device result with only RTC by selecting WebRTC instead of stopping it', async () => {
    const exact =
      'http://media.example.test/index/api/webrtc?app=rtp&stream=recovered%2Fstream&token=A%2BB';
    mockPlaybackStart.mockResolvedValueOnce(
      deviceResult('channel-1', { wsFlv: null, rtc: { url: exact } }),
    );
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    expect(page.currentPlayerType).toBe('webrtc');
    expect(page.videoUrl).toBe(exact);
    expect(page.recordFiles).toEqual([]);
    expect(mockPlaybackStop).not.toHaveBeenCalled();
    expect(mockMessageError).not.toHaveBeenCalled();

    page.playbackStatus = 'playing';
    page.handlePlayerTypeChange('jessibuca');

    expect(page.currentPlayerType).toBe('webrtc');
    expect(page.videoUrl).toBe(exact);
    expect(page.playbackStatus).toBe('playing');
    expect(page.playUrlError).toBe('');
    expect(mockMessageError).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('shows translated missing-URL state and cleans the exact owner for nullable URLs', async () => {
    mockPlaybackStart.mockResolvedValueOnce(
      deviceResult('channel-1', { wsFlv: null, rtc: null, rtcs: null }),
    );
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockMessageError).toHaveBeenCalledWith('video.player.missingUrl');
    expect(page.videoUrl).toBe('');
    expect(page.devicePlaybackResult).toBeNull();
    expect(page.recordFiles).toEqual([]);
    wrapper.unmount();
  });

  it.each([
    ['empty', () => Promise.resolve('')],
    ['rejected', () => Promise.reject(new Error('cloud URL failed'))],
  ])('clears the confirmed cloud selection when the next file URL is %s', async (_, nextUrl) => {
    mockGetFilePlayUrl
      .mockResolvedValueOnce('https://files.example.test/a.mp4?token=A%2BB')
      .mockImplementationOnce(nextUrl);
    const wrapper = mountPage();
    const page = wrapper.vm as any;

    await page.handleFileSelect({ id: 'file-a', startTime: '2026-08-30 01:00:00' });
    expect(page.activeFileId).toBe('file-a');
    expect(page.videoUrl).toContain('/a.mp4');

    await page.handleFileSelect({ id: 'file-b', startTime: '2026-08-30 02:00:00' });

    expect(page.activeFileId).toBe('');
    expect(page.videoUrl).toBe('');
    expect(page.currentPlayTime).toBe(0);
    expect(page.playbackStatus).toBe('idle');
    wrapper.unmount();
  });

  it('does not let a stale cloud-file failure clobber a newer successful selection', async () => {
    const staleUrl = new Deferred<string>();
    mockGetFilePlayUrl
      .mockReturnValueOnce(staleUrl.promise)
      .mockResolvedValueOnce('https://files.example.test/c.mp4?token=C%2BD');
    const wrapper = mountPage();
    const page = wrapper.vm as any;

    const staleSelection = page.handleFileSelect({
      id: 'file-b',
      startTime: '2026-08-30 02:00:00',
    });
    await page.handleFileSelect({ id: 'file-c', startTime: '2026-08-30 03:00:00' });
    staleUrl.reject(new Error('stale URL failed'));
    await staleSelection;

    expect(page.activeFileId).toBe('file-c');
    expect(page.videoUrl).toBe('https://files.example.test/c.mp4?token=C%2BD');
    expect(page.currentPlayTime).toBe(3 * 3600);
    expect(page.playbackStatus).toBe('loading');
    wrapper.unmount();
  });

  it('stops a deferred stale device start without mutating cloud-mode UI', async () => {
    const firstStart = new Deferred<Record<string, unknown>>();
    mockPlaybackStart.mockReturnValueOnce(firstStart.promise);
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);

    page.playbackType = 'cloud';
    await flushPromises();
    firstStart.resolve(deviceResult());
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.playbackType).toBe('cloud');
    expect(page.videoUrl).toBe('');
    expect(page.devicePlaybackResult).toBeNull();
    expect(page.recordFiles).toEqual([]);
    expect(mockMessageError).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('starts a different owner tuple without waiting for a stale start and keeps the new result', async () => {
    const firstStart = new Deferred<Record<string, unknown>>();
    mockPlaybackStart
      .mockReturnValueOnce(firstStart.promise)
      .mockResolvedValueOnce(deviceResult('channel-2'));
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    const replacement = page.handleChannelSelect({
      deviceIdentification: 'device-1',
      channelIdentification: 'channel-2',
    });
    await flushPromises();
    const startsBeforeFirstSettles = mockPlaybackStart.mock.calls.length;
    const resultBeforeFirstSettles = page.devicePlaybackResult?.channelIdentification;

    firstStart.resolve(deviceResult('channel-1'));
    await replacement;
    await flushPromises();

    expect(startsBeforeFirstSettles).toBe(2);
    expect(resultBeforeFirstSettles).toBe('channel-2');
    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStart).toHaveBeenCalledTimes(2);
    expect(page.devicePlaybackResult.channelIdentification).toBe('channel-2');
    expect(page.videoUrl).toContain('stream-channel-2');
    expect(mockMessageError).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('serializes a pending start and its stale stop before a same-tuple remount start', async () => {
    const staleStart = new Deferred<Record<string, unknown>>();
    mockPlaybackStart
      .mockReturnValueOnce(staleStart.promise)
      .mockResolvedValueOnce(deviceResult('channel-1'));
    const firstWrapper = mountPage();
    const firstPage = firstWrapper.vm as any;
    enterDeviceMode(firstPage);
    await flushPromises();
    firstWrapper.unmount();

    const secondWrapper = mountPage();
    const secondPage = secondWrapper.vm as any;
    enterDeviceMode(secondPage);
    await flushPromises();
    const startsBeforeStaleResult = mockPlaybackStart.mock.calls.length;

    staleStart.resolve(deviceResult('channel-1'));
    await flushPromises();

    expect(startsBeforeStaleResult).toBe(1);
    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStart).toHaveBeenCalledTimes(2);
    expect(mockPlaybackStop.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackStart.mock.invocationCallOrder[1],
    );
    expect(secondPage.devicePlaybackResult.channelIdentification).toBe('channel-1');
    secondWrapper.unmount();
  });

  it('serializes a date replacement behind stale-start cleanup for the same owner tuple', async () => {
    const firstStart = new Deferred<Record<string, unknown>>();
    mockPlaybackStart
      .mockReturnValueOnce(firstStart.promise)
      .mockResolvedValueOnce(deviceResult('channel-1'));
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    page.selectedDate = dayjs('2026-09-01');
    const replacement = page.handleDateChange();
    await flushPromises();
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);

    firstStart.resolve(deviceResult('channel-1'));
    await replacement;
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStart).toHaveBeenCalledTimes(2);
    expect(mockPlaybackStart).toHaveBeenLastCalledWith(
      expect.objectContaining({
        startTime: '2026-09-01 00:00:00',
        endTime: '2026-09-01 23:59:59',
      }),
    );
    expect(page.devicePlaybackResult.channelIdentification).toBe('channel-1');
    expect(mockMessageError).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('keeps controls and cleanup bound to the immutable owner that started the stream', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    page.selectedChannel = {
      deviceIdentification: 'device-other',
      channelIdentification: 'channel-other',
    };
    await page.handleSeekForward();
    await page.handleStop();

    expect(mockPlaybackSeek).toHaveBeenCalledWith('device-1', 'channel-1', 30);
    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStop).not.toHaveBeenCalledWith('device-other', 'channel-other');
    wrapper.unmount();
  });

  it('does not let a stale seek overwrite the replacement channel playback clock', async () => {
    const staleSeek = new Deferred<boolean>();
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    mockPlaybackSeek.mockReturnValueOnce(staleSeek.promise);

    const oldSeek = page.handleSeekForward();
    mockPlaybackStart.mockResolvedValueOnce(deviceResult('channel-2'));
    await page.handleChannelSelect({
      deviceIdentification: 'device-1',
      channelIdentification: 'channel-2',
    });
    expect(page.devicePlaybackResult.channelIdentification).toBe('channel-2');
    expect(page.currentPlayTime).toBe(0);

    staleSeek.resolve(true);
    await oldSeek;

    expect(page.devicePlaybackResult.channelIdentification).toBe('channel-2');
    expect(page.currentPlayTime).toBe(0);
    wrapper.unmount();
  });

  it('fences late player events by mount identity and exact-stops only a current fatal owner', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    const staleBridge = mockPlayerEventBridges[mockPlayerEventBridges.length - 1];

    mockPlaybackStart.mockResolvedValueOnce(deviceResult('channel-2'));
    await page.handleChannelSelect({
      deviceIdentification: 'device-1',
      channelIdentification: 'channel-2',
    });
    await flushPromises();
    const currentBridge = mockPlayerEventBridges[mockPlayerEventBridges.length - 1];
    expect(currentBridge).not.toBe(staleBridge);
    page.playbackStatus = 'loading';
    mockPlaybackStop.mockClear();

    staleBridge.play();
    staleBridge.pause();
    staleBridge.error(new Error('stale player error'));
    await flushPromises();

    expect(page.playbackStatus).toBe('loading');
    expect(page.devicePlaybackResult.channelIdentification).toBe('channel-2');
    expect(mockPlaybackStop).not.toHaveBeenCalled();

    currentBridge.play();
    expect(page.playbackStatus).toBe('playing');
    currentBridge.pause();
    expect(page.playbackStatus).toBe('paused');
    currentBridge.error(new Error('current player error'));
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-2');
    expect(page.devicePlaybackResult).toBeNull();
    expect(page.videoUrl).toBe('');
    wrapper.unmount();
  });

  it('serializes every same-owner control before stop and date-replacement start', async () => {
    const pendingPause = new Deferred<boolean>();
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    mockPlaybackPause.mockReturnValueOnce(pendingPause.promise);

    const pauseRequest = page.handlePause();
    const resumeRequest = page.handlePlay();
    const seekRequest = page.handleSeekForward();
    const speedRequest = page.handleSpeedChange(2);
    page.selectedDate = dayjs('2026-09-02');
    const replacement = page.handleDateChange();
    await flushPromises();

    expect(mockPlaybackPause).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackResume).not.toHaveBeenCalled();
    expect(mockPlaybackSeek).not.toHaveBeenCalled();
    expect(mockPlaybackSpeed).not.toHaveBeenCalled();
    expect(mockPlaybackStop).not.toHaveBeenCalled();
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);

    pendingPause.resolve(true);
    await Promise.all([pauseRequest, resumeRequest, seekRequest, speedRequest, replacement]);

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStart).toHaveBeenCalledTimes(2);
    expect(mockPlaybackPause.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackResume.mock.invocationCallOrder[0],
    );
    expect(mockPlaybackResume.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackSeek.mock.invocationCallOrder[0],
    );
    expect(mockPlaybackSeek.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackSpeed.mock.invocationCallOrder[0],
    );
    expect(mockPlaybackSpeed.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackStop.mock.invocationCallOrder[0],
    );
    expect(mockPlaybackStop.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackStart.mock.invocationCallOrder[1],
    );
    wrapper.unmount();
  });

  it('shares the same-tuple control and cleanup barrier across sequential component instances', async () => {
    const pendingPause = new Deferred<boolean>();
    const firstWrapper = mountPage();
    const firstPage = firstWrapper.vm as any;
    enterDeviceMode(firstPage);
    await flushPromises();
    mockPlaybackPause.mockReturnValueOnce(pendingPause.promise);
    const pauseRequest = firstPage.handlePause();
    firstWrapper.unmount();

    const secondWrapper = mountPage();
    const secondPage = secondWrapper.vm as any;
    enterDeviceMode(secondPage);
    await flushPromises();

    expect(mockPlaybackPause).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStop).not.toHaveBeenCalled();
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);

    pendingPause.resolve(true);
    await pauseRequest;
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStart).toHaveBeenCalledTimes(2);
    expect(mockPlaybackPause.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackStop.mock.invocationCallOrder[0],
    );
    expect(mockPlaybackStop.mock.invocationCallOrder[0]).toBeLessThan(
      mockPlaybackStart.mock.invocationCallOrder[1],
    );
    expect(secondPage.devicePlaybackResult.channelIdentification).toBe('channel-1');
    secondWrapper.unmount();
  });

  it('keeps the device media connection through remote pause and resume', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    page.playbackStatus = 'playing';
    const url = page.videoUrl;
    mockPlayerDestroy.mockClear();
    mockPlayerPlay.mockClear();
    mockPlayerPause.mockClear();

    await page.handlePause();

    expect(mockPlaybackPause).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.playbackStatus).toBe('paused');
    expect(mockPlayerPause).not.toHaveBeenCalled();
    expect(mockPlayerDestroy).not.toHaveBeenCalled();
    expect(page.videoUrl).toBe(url);

    await page.handlePlay();

    expect(mockPlaybackResume).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.playbackStatus).toBe('playing');
    expect(mockPlayerPlay).not.toHaveBeenCalled();
    expect(mockPlayerDestroy).not.toHaveBeenCalled();
    expect(page.videoUrl).toBe(url);
    wrapper.unmount();
  });

  it('does not let a device player play event overwrite confirmed remote pause', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    expect(mockPlayerEventBridges).toHaveLength(1);

    page.playbackStatus = 'playing';
    await page.handlePause();
    expect(page.playbackStatus).toBe('paused');

    // The media connection remains alive during a device pause. Jessibuca may emit
    // another play/playing event while its buffered media is still draining; that
    // event must not make the remote pause control disappear.
    mockPlayerEventBridges[0].play();
    expect(page.playbackStatus).toBe('paused');

    await page.handlePlay();
    expect(mockPlaybackResume).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.playbackStatus).toBe('playing');
    wrapper.unmount();
  });

  it('still pauses and resumes the local player for cloud recordings', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    mockGetFilePlayUrl.mockResolvedValue('https://files.example.test/cloud.mp4');
    await page.handleFileSelect({ id: 'cloud-file', startTime: '2026-08-30 01:00:00' });
    await flushPromises();
    mockPlayerPlay.mockClear();
    mockPlayerPause.mockClear();

    await page.handlePause();
    expect(mockPlayerPause).toHaveBeenCalledTimes(1);
    expect(page.playbackStatus).toBe('paused');

    await page.handlePlay();
    expect(mockPlayerPlay).toHaveBeenCalledTimes(1);
    expect(page.playbackStatus).toBe('playing');
    expect(mockPlaybackPause).not.toHaveBeenCalled();
    expect(mockPlaybackResume).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('keeps the playing UI when the device pause request fails', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    page.playbackStatus = 'playing';
    mockPlaybackPause.mockRejectedValueOnce(new Error('pause failed'));

    await page.handlePause();

    expect(page.playbackStatus).toBe('playing');
    expect(mockMessageError).toHaveBeenCalledWith('video.record.playback.playbackFailed');
    wrapper.unmount();
  });

  it('keeps the paused UI when the device resume request fails', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    page.playbackStatus = 'paused';
    mockPlaybackResume.mockRejectedValueOnce(new Error('resume failed'));

    await page.handlePlay();

    expect(page.playbackStatus).toBe('paused');
    expect(mockMessageError).toHaveBeenCalledWith('video.record.playback.playbackFailed');
    wrapper.unmount();
  });

  it('keeps the confirmed speed when the device speed request fails', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    expect(page.currentSpeed).toBe(1);
    mockPlaybackSpeed.mockRejectedValueOnce(new Error('speed failed'));

    await page.handleSpeedChange(2);

    expect(page.currentSpeed).toBe(1);
    expect(mockMessageError).toHaveBeenCalledWith('video.record.playback.playbackFailed');
    wrapper.unmount();
  });

  it.each([
    [
      'throws synchronously',
      () => {
        throw new Error('sync destroy failure');
      },
    ],
    ['rejects asynchronously', () => Promise.reject(new Error('async destroy failure'))],
  ])('still resets and exact-stops the active owner when player destroy %s', async (_, destroy) => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    page.playbackStatus = 'playing';
    page.currentPlayTime = 120;
    page.currentSpeed = 2;
    mockPlayerDestroy.mockImplementationOnce(destroy);

    await expect(page.handleStop()).resolves.toBeUndefined();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.videoUrl).toBe('');
    expect(page.devicePlaybackResult).toBeNull();
    expect(page.playbackStatus).toBe('idle');
    expect(page.currentPlayTime).toBe(0);
    expect(page.currentSpeed).toBe(1);
    wrapper.unmount();
  });

  it('still exact-stops a WebRTC owner when player-type persistence throws during cleanup', async () => {
    mockPlaybackStart.mockResolvedValueOnce(
      deviceResult('channel-1', { wsFlv: null, rtc: deviceResult().rtc }),
    );
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    expect(page.currentPlayerType).toBe('webrtc');

    const setItem = jest.spyOn(Storage.prototype, 'setItem').mockImplementationOnce(() => {
      throw new DOMException('storage unavailable', 'SecurityError');
    });

    try {
      await expect(page.handleStop()).resolves.toBeUndefined();
      expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
      expect(page.videoUrl).toBe('');
      expect(page.devicePlaybackResult).toBeNull();
      expect(page.playbackStatus).toBe('idle');
      expect(page.currentPlayerType).toBe('jessibuca');
    } finally {
      setItem.mockRestore();
      wrapper.unmount();
    }
  });

  it('still exact-stops the immutable owner on unmount when destroy throws synchronously', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    mockPlayerDestroy.mockImplementationOnce(() => {
      throw new Error('sync destroy failure');
    });

    wrapper.unmount();
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
  });

  it('continues the device-to-cloud transition when player destroy rejects', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    page.handlePlayerTypeChange('webrtc');
    mockPlayerDestroy.mockRejectedValueOnce(new Error('destroy rejected'));

    page.playbackType = 'cloud';
    await flushPromises();

    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(page.currentPlayerType).toBe('jessibuca');
    expect(page.videoUrl).toBe('');
    expect(page.devicePlaybackResult).toBeNull();
    expect(mockListByDate).toHaveBeenCalledWith('device-1', 'channel-1', expect.any(String));
    wrapper.unmount();
  });

  it.each([
    ['a null result', null, TypeError],
    [
      'a malformed URL value',
      deviceResult('channel-1', {
        wsFlv: {
          get url() {
            throw new TypeError('malformed URL value');
          },
        },
        rtc: null,
      }),
      TypeError,
    ],
    [
      'an unexpected result getter failure',
      Object.defineProperty(deviceResult(), 'wsFlv', {
        get() {
          throw new RangeError('unexpected getter failure');
        },
      }),
      RangeError,
    ],
  ])(
    'exact-stops after playbackStart returns %s before rethrowing',
    async (_, result, errorType) => {
      mockPlaybackStart.mockResolvedValueOnce(result);
      const wrapper = mountPage();
      const page = wrapper.vm as any;
      page.playbackType = 'device';
      // 单选框是 v-model + @change 两件事；只改 v-model 会让 preferredPlaybackType
      // 停在 'cloud'，随后 refreshDeviceCapability 会把模式又扳回去。
      page.handlePlaybackTypeChange();
      await flushPromises();

      await expect(
        page.handleChannelSelect({
          deviceIdentification: 'device-1',
          channelIdentification: 'channel-1',
        }),
      ).rejects.toBeInstanceOf(errorType);

      expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
      expect(page.videoUrl).toBe('');
      expect(page.devicePlaybackResult).toBeNull();
      expect(page.recordFiles).toEqual([]);
      expect(page.filesLoading).toBe(false);
      expect(mockMessageError).not.toHaveBeenCalled();
      wrapper.unmount();
    },
  );

  it('switches to the download session for fast review and stops it on the download endpoint', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();

    // 标准回放先起来：走 playback 端点
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);
    expect(mockDownloadStart).not.toHaveBeenCalled();

    await page.handleDeviceFetchSpeedChange(4);
    await flushPromises();

    // 换会话要先停掉旧的，且停在它自己的端点上
    expect(mockPlaybackStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockDownloadStart).toHaveBeenCalledTimes(1);
    expect(mockDownloadStart).toHaveBeenLastCalledWith(
      expect.objectContaining({
        deviceIdentification: 'device-1',
        channelIdentification: 'channel-1',
        downloadSpeed: 4,
      }),
    );
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);

    mockPlaybackStop.mockClear();
    await page.handleStop();
    await flushPromises();

    // 用 download 起的会话必须用 download 停，不能落到 playback 端点上
    expect(mockDownloadStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStop).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('refuses transport controls during fast review without hitting the backend', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    await page.handleDeviceFetchSpeedChange(2);
    await flushPromises();

    await page.handlePause();
    await page.handlePlay();
    await page.handleSeekForward();
    await page.handleSpeedChange(2);

    // DOWNLOAD 会话不接受这些指令，前端就地拦下，不该发出任何请求
    expect(mockPlaybackPause).not.toHaveBeenCalled();
    expect(mockPlaybackResume).not.toHaveBeenCalled();
    expect(mockPlaybackSeek).not.toHaveBeenCalled();
    expect(mockPlaybackSpeed).not.toHaveBeenCalled();
    expect(mockMessageInfo).toHaveBeenCalled();
    wrapper.unmount();
  });

  it('falls back to the playback session when fast review is switched off', async () => {
    const wrapper = mountPage();
    const page = wrapper.vm as any;
    enterDeviceMode(page);
    await flushPromises();
    await page.handleDeviceFetchSpeedChange(8);
    await flushPromises();
    expect(mockDownloadStart).toHaveBeenCalledTimes(1);

    mockPlaybackStart.mockClear();
    await page.handleDeviceFetchSpeedChange(1);
    await flushPromises();

    expect(mockDownloadStop).toHaveBeenCalledWith('device-1', 'channel-1');
    expect(mockPlaybackStart).toHaveBeenCalledTimes(1);
    expect(mockDownloadStart).toHaveBeenCalledTimes(1);
    expect(page.deviceFetchSpeed).toBe(1);
    wrapper.unmount();
  });
});
