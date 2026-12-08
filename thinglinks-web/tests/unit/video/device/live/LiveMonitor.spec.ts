import { defineComponent, ref, shallowRef } from 'vue';
import { flushPromises, mount } from '@vue/test-utils';
import { useTalk } from '/@/views/video/device/live/hooks/useTalk';
import { playStart, playStop } from '/@/api/video/stream/play';
import { capability as fetchDeviceCapability } from '/@/api/video/device/info';
import LiveMonitor from '/@/views/video/device/live/index.vue';

jest.mock('/@/views/video/device/live/hooks/useTalk', () => ({ useTalk: jest.fn() }));
jest.mock('/@/api/video/stream/play', () => ({
  playStart: jest.fn(),
  playStop: jest.fn(),
}));
jest.mock('/@/api/video/media/proxy', () => ({ getPlayUrl: jest.fn() }));
jest.mock('/@/api/video/media/push', () => ({ getPlayUrl: jest.fn() }));
jest.mock('/@/api/video/device/channel', () => ({ page: jest.fn() }));
// 非国标协议的对讲入口按设备能力位开闸，真接口会把 axios/router/store 整条链拉进来
jest.mock('/@/api/video/device/info', () => ({ capability: jest.fn() }));

jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}));

jest.mock('/@/hooks/web/useMessage', () => ({
  useMessage: () => ({
    createConfirm: jest.fn(),
    createMessage: {
      success: jest.fn(),
      warning: jest.fn(),
      info: jest.fn(),
      error: jest.fn(),
    },
  }),
}));

jest.mock('/@/components/Modal', () => ({
  BasicModal: defineComponent({ template: '<div><slot /></div>' }),
  useModal: () => [jest.fn(), { openModal: jest.fn() }],
}));

jest.mock('/@/components/Icon', () => ({
  Icon: defineComponent({ template: '<span aria-hidden="true" />' }),
}));

jest.mock('/@/views/video/device/live/components/SourceTree.vue', () => ({
  __esModule: true,
  default: defineComponent({ name: 'SourceTree', template: '<div />' }),
}));

jest.mock('/@/views/video/device/live/components/VideoCell.vue', () => ({
  __esModule: true,
  default: defineComponent({
    name: 'VideoCell',
    props: {
      cellIndex: { type: Number, required: true },
      source: { type: Object, default: null },
      playUrl: { type: String, default: '' },
      playerToken: { type: String, default: '' },
      playerType: { type: String, default: '' },
      status: { type: String, default: '' },
    },
    emits: [
      'select',
      'close',
      'drop',
      'swap',
      'retry',
      'show-urls',
      'playing',
      'media-ready',
      'media-unavailable',
      'player-change',
      'error',
    ],
    template: '<div class="video-cell" />',
  }),
}));

jest.mock('/@/views/video/device/live/components/ControlPanel.vue', () => ({
  __esModule: true,
  default: defineComponent({ name: 'ControlPanel', template: '<aside />' }),
}));

const mockedUseTalk = useTalk as jest.MockedFunction<typeof useTalk>;
const mockedPlayStart = playStart as jest.MockedFunction<typeof playStart>;
const mockedCapability = fetchDeviceCapability as jest.MockedFunction<typeof fetchDeviceCapability>;
const mockedPlayStop = playStop as jest.MockedFunction<typeof playStop>;

function channel(channelIdentification: string, overrides: Record<string, unknown> = {}) {
  return {
    sourceType: 'channel' as const,
    deviceIdentification: 'device-1',
    channelIdentification,
    channelName: channelIdentification,
    talkCapability: true,
    accessProtocol: 'GB28181',
    ...overrides,
  };
}

function streamInfo(channelIdentification: string): Awaited<ReturnType<typeof playStart>> {
  return {
    wsFlv: { url: `ws://media.example.invalid/${channelIdentification}.flv` },
    flv: { url: `http://media.example.invalid/${channelIdentification}.flv` },
    hls: { url: `http://media.example.invalid/${channelIdentification}.m3u8` },
    rtcs: { url: `https://media.example.invalid/${channelIdentification}/webrtc` },
  } as Awaited<ReturnType<typeof playStart>>;
}

function playerIdentity(vm: any, index: number, playerType = vm.globalPlayerType) {
  return {
    playUrl: vm.cells[index].playUrl,
    playerType,
    playerToken: vm.cells[index].playerToken,
  };
}

function createTalkHarness(events: string[]) {
  const state = ref<'idle' | 'requesting' | 'talking' | 'noAnswer' | 'failed'>('idle');
  const start = jest.fn(async () => {
    events.push('talk-start');
    state.value = 'requesting';
  });
  const stop = jest.fn(async () => {
    events.push('talk-stop');
    state.value = 'idle';
  });
  const channelChanged = jest.fn(async () => {
    events.push('talk-channel-changed');
    state.value = 'idle';
  });
  const playbackInterrupted = jest.fn(async () => {
    events.push('talk-playback-interrupted');
    state.value = 'idle';
  });
  const setDisabledReason = jest.fn();
  const dispose = jest.fn(async () => {
    events.push('talk-dispose');
    state.value = 'idle';
  });

  mockedUseTalk.mockReturnValue({
    state,
    elapsed: ref(0),
    error: shallowRef(null),
    disabledReason: ref(null),
    audioInputs: ref([]),
    selectedAudioInputId: ref(''),
    setDisabledReason,
    selectAudioInput: jest.fn(),
    start,
    stop,
    channelChanged,
    playbackInterrupted,
    dispose,
  });

  return {
    state,
    start,
    stop,
    channelChanged,
    playbackInterrupted,
    setDisabledReason,
    dispose,
  };
}

function mountMonitor(events: string[]) {
  mockedPlayStart.mockImplementation(async (params) => {
    events.push(`play-start:${params.channelIdentification}`);
    return streamInfo(params.channelIdentification);
  });
  mockedPlayStop.mockImplementation(async (_device, channelIdentification) => {
    events.push(`play-stop:${channelIdentification}`);
    return true;
  });
  const talk = createTalkHarness(events);
  const wrapper = mount(LiveMonitor, {
    global: {
      stubs: {
        AButton: true,
        ADescriptions: true,
        ADescriptionsItem: true,
        AEmpty: true,
        ARadioButton: true,
        ARadioGroup: true,
        ASelect: true,
        ATag: true,
        ATooltip: true,
        ATypographyParagraph: true,
      },
    },
  });
  return { wrapper, talk };
}

describe('LiveMonitor media/talk lifecycle integration', () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it('keeps mediaReady false until a real playing/media-ready signal and clears it on unavailable', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    expect(vm.cells[0].status).toBe('playing');
    expect(vm.cells[0].mediaReady).toBe(false);

    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    expect(vm.cells[0].mediaReady).toBe(true);

    await vm.handleTalkStart();
    expect(talk.start).toHaveBeenCalledWith({
      deviceIdentification: 'device-1',
      channelIdentification: 'channel-1',
    });

    await vm.handleCellMediaUnavailable(0);
    expect(vm.cells[0].mediaReady).toBe(false);
    expect(talk.playbackInterrupted).toHaveBeenCalledTimes(1);
    wrapper.unmount();
  });

  it('finishes exact talk cleanup before stopping and replacing the source', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    events.splice(0);

    await vm.handleCellDrop(0, channel('channel-2'));

    expect(events).toEqual(['talk-channel-changed', 'play-stop:channel-1', 'play-start:channel-2']);
    expect(vm.cells[0].source.channelIdentification).toBe('channel-2');
    expect(vm.cells[0].mediaReady).toBe(false);
    wrapper.unmount();
  });

  it('blocks a new talk immediately while source replacement cleanup is pending', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    let resolveCleanup!: () => void;
    const cleanup = new Promise<void>((resolve) => {
      resolveCleanup = resolve;
    });
    talk.channelChanged.mockImplementationOnce(async () => cleanup);
    talk.start.mockClear();

    const replacing = vm.handleCellDrop(0, channel('channel-B'));
    await flushPromises();

    expect(vm.cells[0].mediaReady).toBe(false);
    expect(vm.cells[0].transitionToken).not.toBe(0);
    await vm.handleTalkStart();
    expect(talk.start).not.toHaveBeenCalled();

    resolveCleanup();
    await replacing;
    wrapper.unmount();
  });

  it('cleans talk and clears every occupied readiness flag before changing player', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    events.splice(0);

    await vm.onGlobalPlayerChange('flv');
    await flushPromises();

    expect(events[0]).toBe('talk-playback-interrupted');
    expect(talk.playbackInterrupted).toHaveBeenCalledTimes(1);
    expect(vm.globalPlayerType).toBe('flv');
    expect(vm.cells[0].mediaReady).toBe(false);
    expect(vm.cells[0].playUrl).toBe('http://media.example.invalid/channel-1.flv');
    wrapper.unmount();
  });

  it('lets a latest same-player selection cancel an older pending player change', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    let resolveCleanup!: () => void;
    const cleanup = new Promise<void>((resolve) => {
      resolveCleanup = resolve;
    });
    talk.playbackInterrupted.mockImplementationOnce(async () => cleanup);

    const toFlv = vm.onGlobalPlayerChange('flv');
    await flushPromises();
    await vm.onGlobalPlayerChange('jessibuca');
    resolveCleanup();
    await toFlv;

    expect(vm.globalPlayerType).toBe('jessibuca');
    expect(vm.cells[0].playUrl).toBe('ws://media.example.invalid/channel-1.flv');
    wrapper.unmount();
  });

  it('requires the WebRTC adapter mediaReady signal instead of video playing alone', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    vm.globalPlayerType = 'webrtc';
    vm.cells[0].playUrl = 'https://media.example.invalid/channel-1/webrtc';

    const identity = playerIdentity(vm, 0, 'webrtc');
    vm.handleCellPlaying(0, identity);
    expect(vm.cells[0].mediaReady).toBe(false);

    vm.handleCellMediaReady(0, identity);
    expect(vm.cells[0].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('rejects late readiness while the current cell is loading, failed, or transitioning', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    const identity = playerIdentity(vm, 0);

    vm.cells[0].status = 'loading';
    vm.handleCellMediaReady(0, identity);
    expect(vm.cells[0].mediaReady).toBe(false);

    vm.cells[0].status = 'error';
    vm.handleCellPlaying(0, identity);
    expect(vm.cells[0].mediaReady).toBe(false);

    vm.cells[0].status = 'playing';
    vm.cells[0].transitionToken = 999;
    vm.handleCellMediaReady(0, identity);
    expect(vm.cells[0].mediaReady).toBe(false);
    wrapper.unmount();
  });

  it('fences old player signals after switching away and back to the same mode and URL', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    const firstJessibucaIdentity = playerIdentity(vm, 0);
    await vm.onGlobalPlayerChange('flv');
    await vm.onGlobalPlayerChange('jessibuca');
    const replacementIdentity = playerIdentity(vm, 0);
    vm.handleCellMediaReady(0, replacementIdentity);

    expect(replacementIdentity.playUrl).toBe(firstJessibucaIdentity.playUrl);
    expect(replacementIdentity.playerToken).not.toBe(firstJessibucaIdentity.playerToken);
    await vm.handleCellMediaUnavailable(0, firstJessibucaIdentity);
    await vm.handleCellError(0, { error: new Error('late old player'), ...firstJessibucaIdentity });
    expect(vm.cells[0].status).toBe('playing');
    expect(vm.cells[0].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('ignores late unavailable and error signals from a replaced player', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    const staleIdentity = playerIdentity(vm, 0);
    await vm.handleCellDrop(0, channel('channel-2'));
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    talk.playbackInterrupted.mockClear();

    await vm.handleCellMediaUnavailable(0, staleIdentity);
    await vm.handleCellError(0, { error: new Error('late'), ...staleIdentity });

    expect(vm.cells[0].source.channelIdentification).toBe('channel-2');
    expect(vm.cells[0].status).toBe('playing');
    expect(vm.cells[0].mediaReady).toBe(true);
    expect(talk.playbackInterrupted).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('ignores old lifecycle signals when a replacement resolves to the same URL and player type', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;
    mockedPlayStart.mockImplementation(async () => streamInfo('shared-endpoint'));

    await vm.handleCellDrop(0, channel('channel-A'));
    const staleIdentity = playerIdentity(vm, 0);
    await vm.handleCellDrop(0, channel('channel-B'));
    const currentIdentity = playerIdentity(vm, 0);
    vm.handleCellMediaReady(0, currentIdentity);
    talk.playbackInterrupted.mockClear();

    expect(currentIdentity.playUrl).toBe(staleIdentity.playUrl);
    expect(currentIdentity.playerType).toBe(staleIdentity.playerType);
    expect(currentIdentity.playerToken).not.toBe(staleIdentity.playerToken);

    await vm.handleCellMediaUnavailable(0, staleIdentity);
    await vm.handleCellError(0, { error: new Error('late'), ...staleIdentity });

    expect(vm.cells[0].source.channelIdentification).toBe('channel-B');
    expect(vm.cells[0].status).toBe('playing');
    expect(vm.cells[0].mediaReady).toBe(true);
    expect(talk.playbackInterrupted).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('does not let error cleanup finishing late mark a replacement source as failed', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    const staleIdentity = playerIdentity(vm, 0);
    vm.handleCellMediaReady(0, staleIdentity);
    await vm.handleTalkStart();

    let resolveCleanup!: () => void;
    const cleanup = new Promise<void>((resolve) => {
      resolveCleanup = resolve;
    });
    talk.playbackInterrupted.mockImplementationOnce(async () => cleanup);

    const lateError = vm.handleCellError(0, { error: new Error('decoder'), ...staleIdentity });
    await flushPromises();
    const replaceSource = vm.handleCellDrop(0, channel('channel-B'));
    await flushPromises();
    resolveCleanup();
    await Promise.all([lateError, replaceSource]);

    expect(vm.cells[0].source.channelIdentification).toBe('channel-B');
    expect(vm.cells[0].status).toBe('playing');
    wrapper.unmount();
  });

  it('fences rapid A-to-B drops and cleans a late A start response', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;
    let resolveA!: (value: ReturnType<typeof streamInfo>) => void;
    let resolveB!: (value: ReturnType<typeof streamInfo>) => void;
    const responseA = new Promise<ReturnType<typeof streamInfo>>((resolve) => {
      resolveA = resolve;
    });
    const responseB = new Promise<ReturnType<typeof streamInfo>>((resolve) => {
      resolveB = resolve;
    });
    mockedPlayStart.mockImplementation((params) =>
      params.channelIdentification === 'channel-A' ? responseA : responseB,
    );

    const startA = vm.handleCellDrop(0, channel('channel-A'));
    await flushPromises();
    const startB = vm.handleCellDrop(0, channel('channel-B'));
    await flushPromises();
    resolveB(streamInfo('channel-B'));
    await startB;
    resolveA(streamInfo('channel-A'));
    await startA;

    expect(vm.cells[0].source.channelIdentification).toBe('channel-B');
    expect(vm.cells[0].playUrl).toBe('ws://media.example.invalid/channel-B.flv');
    expect(
      mockedPlayStop.mock.calls.filter(([, channelId]) => channelId === 'channel-A'),
    ).toHaveLength(2);
    wrapper.unmount();
  });

  it('waits for an invalidated same-channel start before starting its replacement', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;
    let resolveFirst!: (value: ReturnType<typeof streamInfo>) => void;
    const firstResponse = new Promise<ReturnType<typeof streamInfo>>((resolve) => {
      resolveFirst = resolve;
    });
    let startCount = 0;
    mockedPlayStart.mockImplementation((params) => {
      events.push(`play-start:${params.channelIdentification}`);
      startCount += 1;
      return startCount === 1 ? firstResponse : Promise.resolve(streamInfo('channel-A'));
    });

    const first = vm.handleCellDrop(0, channel('channel-A', { id: 'attempt-A1' }));
    await flushPromises();
    const second = vm.handleCellDrop(0, channel('channel-A', { id: 'attempt-A2' }));
    await flushPromises();

    expect(mockedPlayStart).toHaveBeenCalledTimes(1);
    resolveFirst(streamInfo('channel-A'));
    await Promise.all([first, second]);

    const startIndexes = events
      .map((event, index) => (event === 'play-start:channel-A' ? index : -1))
      .filter((index) => index >= 0);
    expect(startIndexes).toHaveLength(2);
    expect(events.slice(startIndexes[1] + 1)).not.toContain('play-stop:channel-A');
    expect(vm.cells[0].source.channelIdentification).toBe('channel-A');
    expect(vm.cells[0].status).toBe('playing');
    wrapper.unmount();
  });

  it('stops the current same-channel attempt when its URL resolution fails', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;
    let resolveFirst!: (value: ReturnType<typeof streamInfo>) => void;
    const firstResponse = new Promise<ReturnType<typeof streamInfo>>((resolve) => {
      resolveFirst = resolve;
    });
    let startCount = 0;
    mockedPlayStart.mockImplementation((params) => {
      events.push(`play-start:${params.channelIdentification}`);
      startCount += 1;
      return startCount === 1 ? firstResponse : Promise.resolve({} as any);
    });

    const first = vm.handleCellDrop(0, channel('channel-A'));
    await flushPromises();
    const second = vm.handleCellDrop(0, channel('channel-A'));
    await flushPromises();
    resolveFirst(streamInfo('channel-A'));
    await Promise.all([first, second]);

    expect(mockedPlayStart).toHaveBeenCalledTimes(2);
    expect(vm.cells[0].status).toBe('error');
    expect(events.at(-1)).toBe('play-stop:channel-A');
    wrapper.unmount();
  });

  it('does not allow the same backend channel key to occupy two cells', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A', { id: 'cell-0-metadata' }));
    await vm.handleCellDrop(1, channel('channel-A', { id: 'cell-1-metadata' }));

    expect(mockedPlayStart).toHaveBeenCalledTimes(1);
    expect(vm.cells[0].source.channelIdentification).toBe('channel-A');
    expect(vm.cells[1].source).toBeNull();
    wrapper.unmount();
  });

  it('does not interrupt the exact talk owner when another cell is replaced', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellSelect(0);
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    talk.channelChanged.mockClear();
    events.splice(0);

    await vm.handleCellDrop(1, channel('channel-C'));

    expect(talk.channelChanged).not.toHaveBeenCalled();
    expect(talk.state.value).toBe('requesting');
    expect(vm.activeIndex).toBe(0);
    expect(events).toEqual(['play-stop:channel-B', 'play-start:channel-C']);
    wrapper.unmount();
  });

  it('commits only the latest cell selection while exact talk cleanup is pending', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellDrop(2, channel('channel-C'));
    await vm.handleCellSelect(0);
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    let resolveCleanup!: () => void;
    const cleanup = new Promise<void>((resolve) => {
      resolveCleanup = resolve;
    });
    talk.channelChanged.mockImplementationOnce(async () => cleanup);
    talk.start.mockClear();

    const selectB = vm.handleCellSelect(1);
    await flushPromises();
    const selectC = vm.handleCellSelect(2);
    await flushPromises();

    expect(vm.activeIndex).toBe(0);
    await vm.handleTalkStart();
    expect(talk.start).not.toHaveBeenCalled();

    resolveCleanup();
    await Promise.all([selectB, selectC]);
    expect(vm.activeIndex).toBe(2);
    wrapper.unmount();
  });

  it('keeps the newest replacement when an older source stop finishes last', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    let resolveFirstStop!: () => void;
    let channelAStops = 0;
    const firstStop = new Promise<void>((resolve) => {
      resolveFirstStop = resolve;
    });
    mockedPlayStop.mockImplementation(async (_device, channelIdentification) => {
      if (channelIdentification === 'channel-A' && channelAStops++ === 0) {
        await firstStop;
      }
      return true;
    });
    mockedPlayStart.mockImplementation(async (params) => streamInfo(params.channelIdentification));

    const replaceWithB = vm.handleCellDrop(0, channel('channel-B'));
    await flushPromises();
    const replaceWithC = vm.handleCellDrop(0, channel('channel-C'));
    await replaceWithC;
    resolveFirstStop();
    await replaceWithB;

    expect(vm.cells[0].source.channelIdentification).toBe('channel-C');
    expect(vm.cells[0].playUrl).toBe('ws://media.example.invalid/channel-C.flv');
    expect(mockedPlayStart).not.toHaveBeenCalledWith(
      expect.objectContaining({ channelIdentification: 'channel-B' }),
    );
    wrapper.unmount();
  });

  it('clears real-media readiness for both player instances when cells are swapped', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    const oldIdentityA = playerIdentity(vm, 0);
    const oldIdentityB = playerIdentity(vm, 1);
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    vm.handleCellMediaReady(1, playerIdentity(vm, 1));

    await vm.handleCellSwap(1, 0);

    const currentIdentityB = playerIdentity(vm, 0);
    const currentIdentityA = playerIdentity(vm, 1);
    vm.handleCellMediaReady(0, currentIdentityB);
    vm.handleCellMediaReady(1, currentIdentityA);
    await vm.handleCellMediaUnavailable(0, oldIdentityB);
    await vm.handleCellError(0, { error: new Error('late B'), ...oldIdentityB });
    await vm.handleCellMediaUnavailable(1, oldIdentityA);
    await vm.handleCellError(1, { error: new Error('late A'), ...oldIdentityA });

    expect(vm.cells[0].source.channelIdentification).toBe('channel-B');
    expect(vm.cells[1].source.channelIdentification).toBe('channel-A');
    expect(currentIdentityB.playerToken).not.toBe(oldIdentityB.playerToken);
    expect(currentIdentityA.playerToken).not.toBe(oldIdentityA.playerToken);
    expect(vm.cells[0].status).toBe('playing');
    expect(vm.cells[1].status).toBe('playing');
    expect(vm.cells[0].mediaReady).toBe(true);
    expect(vm.cells[1].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('cleans a talk owner and readiness before maximizing away its player', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellSelect(1);
    vm.handleCellMediaReady(1, playerIdentity(vm, 1));
    await vm.handleTalkStart();
    talk.playbackInterrupted.mockClear();

    await vm.handleCellDblClick(0);

    expect(talk.playbackInterrupted).toHaveBeenCalledTimes(1);
    expect(vm.cells[1].mediaReady).toBe(false);
    expect(vm.maximizedIndex).toBe(0);
    wrapper.unmount();
  });

  it('uses a fresh player identity when a hidden cell is restored after maximize', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    const hiddenPlayerIdentity = playerIdentity(vm, 1);
    await vm.handleCellDblClick(0);
    await vm.handleCellDblClick(0);
    const restoredPlayerIdentity = playerIdentity(vm, 1);
    vm.handleCellMediaReady(1, restoredPlayerIdentity);

    expect(restoredPlayerIdentity.playerToken).not.toBe(hiddenPlayerIdentity.playerToken);
    await vm.handleCellMediaUnavailable(1, hiddenPlayerIdentity);
    expect(vm.cells[1].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('renews the restored target identity when switching directly between maximized cells', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellDblClick(0);
    const hiddenIdentityB = playerIdentity(vm, 1);

    await vm.handleCellDblClick(1);
    const restoredIdentityB = playerIdentity(vm, 1);
    vm.handleCellMediaReady(1, restoredIdentityB);
    await vm.handleCellMediaUnavailable(1, hiddenIdentityB);
    await vm.handleCellError(1, { error: new Error('late hidden B'), ...hiddenIdentityB });

    expect(restoredIdentityB.playerToken).not.toBe(hiddenIdentityB.playerToken);
    expect(vm.cells[1].status).toBe('playing');
    expect(vm.cells[1].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('renews restored identities when Escape exits maximize', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellDblClick(0);
    const hiddenIdentityB = playerIdentity(vm, 1);

    vm.onKeyDown(new KeyboardEvent('keydown', { key: 'Escape' }));
    await flushPromises();
    const restoredIdentityB = playerIdentity(vm, 1);
    vm.handleCellMediaReady(1, restoredIdentityB);
    await vm.handleCellMediaUnavailable(1, hiddenIdentityB);
    await vm.handleCellError(1, { error: new Error('late hidden B'), ...hiddenIdentityB });

    expect(restoredIdentityB.playerToken).not.toBe(hiddenIdentityB.playerToken);
    expect(vm.cells[1].status).toBe('playing');
    expect(vm.cells[1].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('renews restored identities when a layout change clears maximize', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellDblClick(0);
    const hiddenIdentityB = playerIdentity(vm, 1);

    vm.currentLayout = 9;
    await flushPromises();
    const restoredIdentityB = playerIdentity(vm, 1);
    vm.handleCellMediaReady(1, restoredIdentityB);
    await vm.handleCellMediaUnavailable(1, hiddenIdentityB);
    await vm.handleCellError(1, { error: new Error('late hidden B'), ...hiddenIdentityB });

    expect(restoredIdentityB.playerToken).not.toBe(hiddenIdentityB.playerToken);
    expect(vm.cells[1].status).toBe('playing');
    expect(vm.cells[1].mediaReady).toBe(true);
    wrapper.unmount();
  });

  it('finishes exact talk cleanup before closing its owner cell', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    vm.handleCellMediaReady(0, playerIdentity(vm, 0));
    await vm.handleTalkStart();
    events.splice(0);

    await vm.handleCellClose(0);

    expect(events).toEqual(['talk-channel-changed', 'play-stop:channel-A']);
    expect(vm.cells[0].status).toBe('empty');
    wrapper.unmount();
  });

  it('cleans talk before a layout removes its owner player and stream', async () => {
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    await vm.handleCellSelect(1);
    vm.handleCellMediaReady(1, playerIdentity(vm, 1));
    await vm.handleTalkStart();
    events.splice(0);

    vm.currentLayout = 1;
    await flushPromises();

    expect(events.indexOf('talk-channel-changed')).toBeGreaterThanOrEqual(0);
    expect(events.indexOf('play-stop:channel-B')).toBeGreaterThan(
      events.indexOf('talk-channel-changed'),
    );
    expect(vm.cells).toHaveLength(1);
    wrapper.unmount();
  });

  it('disposes talk before initiating every preview stop in parallel on unmount', async () => {
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-A'));
    await vm.handleCellDrop(1, channel('channel-B'));
    let resolveFirstStop!: () => void;
    const firstStop = new Promise<void>((resolve) => {
      resolveFirstStop = resolve;
    });
    mockedPlayStop.mockImplementation(async (_device, channelIdentification) => {
      events.push(`play-stop:${channelIdentification}`);
      if (channelIdentification === 'channel-A') await firstStop;
      return true;
    });
    events.splice(0);
    wrapper.unmount();
    await flushPromises();

    expect(talk.dispose).toHaveBeenCalledTimes(1);
    expect(events).toEqual(['talk-dispose', 'play-stop:channel-A', 'play-stop:channel-B']);
    resolveFirstStop();
    await flushPromises();
  });

  it('opens talk for a protocol without a per-channel flag on the device capability alone', async () => {
    // 车载终端的对讲是平台按指令单独建的一路音频链路，不复用在播那一路，
    // 也没有目录同步来的通道能力位——这两点都按国标要求就等于功能做好了也点不到
    mockedCapability.mockResolvedValue({ broadcast: true } as any);
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(
      0,
      channel('channel-1', { accessProtocol: 'JT1078', talkCapability: undefined }),
    );
    await flushPromises();

    expect(mockedCapability).toHaveBeenCalledWith('device-1');
    expect(talk.setDisabledReason).toHaveBeenLastCalledWith(null);
    wrapper.unmount();
    await flushPromises();
  });

  it('keeps talk closed when the device capability says the protocol cannot talk', async () => {
    mockedCapability.mockResolvedValue({ broadcast: false } as any);
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(
      0,
      channel('channel-1', { accessProtocol: 'JT1078', talkCapability: undefined }),
    );
    await flushPromises();

    expect(talk.setDisabledReason).toHaveBeenLastCalledWith('protocol-no-talk');
    wrapper.unmount();
    await flushPromises();
  });

  it('treats a failed capability read as no talk instead of leaving the button live', async () => {
    // 这个开关只影响入口可见性，读不到就当不支持，宁缺勿滥
    mockedCapability.mockRejectedValue(new Error('unavailable'));
    const events: string[] = [];
    const { wrapper, talk } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(
      0,
      channel('channel-1', { accessProtocol: 'JT1078', talkCapability: undefined }),
    );
    await flushPromises();

    expect(talk.setDisabledReason).toHaveBeenLastCalledWith('protocol-no-talk');
    wrapper.unmount();
    await flushPromises();
  });

  it('never asks the capability endpoint for GB28181 channels', async () => {
    // 国标的对讲能力是目录同步按通道上报的，设备维度那一问没有意义，白刷一次请求
    mockedCapability.mockClear();
    const events: string[] = [];
    const { wrapper } = mountMonitor(events);
    const vm = wrapper.vm as any;

    await vm.handleCellDrop(0, channel('channel-1'));
    await flushPromises();

    expect(mockedCapability).not.toHaveBeenCalled();
    wrapper.unmount();
    await flushPromises();
  });
});
