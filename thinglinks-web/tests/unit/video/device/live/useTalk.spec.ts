import { BroadcastApiError } from '/@/api/video/stream/broadcast';
import type {
  BroadcastStartResult,
  BroadcastStatusResult,
} from '/@/api/video/stream/model/broadcastModel';
import {
  useTalk,
  type TalkApiClient,
  type TalkLifecycleEvent,
  type TalkLifecycleSource,
  type TalkPushAdapter,
} from '/@/views/video/device/live/hooks/useTalk';

jest.mock('/@/utils/http/axios', () => ({
  defHttp: { request: jest.fn() },
}));

jest.mock('/@/api/video/stream/broadcastUnload', () => ({
  broadcastStopOnUnload: jest.fn(),
}));

class Deferred<T> {
  readonly promise: Promise<T>;
  private resolvePromise!: (value: T) => void;
  private rejectPromise!: (reason: unknown) => void;

  constructor() {
    this.promise = new Promise<T>((resolve, reject) => {
      this.resolvePromise = resolve;
      this.rejectPromise = reject;
    });
  }

  resolve(value: T) {
    this.resolvePromise(value);
  }

  reject(reason: unknown) {
    this.rejectPromise(reason);
  }
}

class FakeTrack {
  readonly kind = 'audio';
  readonly stop = jest.fn();
}

class FakeStream {
  readonly track = new FakeTrack();

  getAudioTracks() {
    return [this.track] as unknown as MediaStreamTrack[];
  }

  getTracks() {
    return [this.track] as unknown as MediaStreamTrack[];
  }
}

class FakeLifecycle implements TalkLifecycleSource {
  visible = true;
  private readonly listeners = new Map<TalkLifecycleEvent, Set<() => void>>();

  isVisible = () => this.visible;

  addEventListener = (type: TalkLifecycleEvent, listener: () => void) => {
    const listeners = this.listeners.get(type) || new Set<() => void>();
    listeners.add(listener);
    this.listeners.set(type, listeners);
    return () => listeners.delete(listener);
  };

  emit(type: TalkLifecycleEvent) {
    for (const listener of this.listeners.get(type) || []) listener();
  }
}

const START_RESULT: BroadcastStartResult = {
  sessionId: 'session-1',
  mediaIdentification: 'media-1',
  publishUrl:
    'https://media.example.test/index/api/webrtc?app=talk&stream=device-1_channel-1&token=private-token',
  app: 'talk',
  stream: 'device-1_channel-1',
  tokenExpiresAt: '2026-08-30T00:01:00Z',
  waitInviteTimeoutSeconds: 10,
};

const TALKING_STATUS: BroadcastStatusResult = {
  sessionId: 'session-1',
  status: 'Ok',
  publishReady: true,
  deviceReady: true,
  elapsedSeconds: 0,
};

const SOURCE = {
  deviceIdentification: 'device-1',
  channelIdentification: 'channel-1',
};

async function flushPromises(rounds = 20): Promise<void> {
  for (let index = 0; index < rounds; index += 1) await Promise.resolve();
}

async function advanceTime(ms: number): Promise<void> {
  jest.advanceTimersByTime(ms);
  await flushPromises();
}

function createHarness(options?: {
  api?: Partial<TalkApiClient>;
  mediaDevices?: Partial<Pick<MediaDevices, 'getUserMedia' | 'enumerateDevices'>>;
  push?: Partial<TalkPushAdapter>;
  lifecycle?: FakeLifecycle;
  requestingPollIntervalMs?: number;
  talkingHeartbeatIntervalMs?: number;
  statusRequestTimeoutMs?: number;
  stopTimeoutMs?: number;
}) {
  const streams: FakeStream[] = [];
  const getUserMedia = jest.fn(async () => {
    const stream = new FakeStream();
    streams.push(stream);
    return stream as unknown as MediaStream;
  });
  const enumerateDevices = jest.fn(async () => [
    {
      deviceId: 'mic-1',
      groupId: 'group-1',
      kind: 'audioinput' as MediaDeviceKind,
      label: 'Desk microphone',
      toJSON: () => ({}),
    },
    {
      deviceId: 'speaker-1',
      groupId: 'group-1',
      kind: 'audiooutput' as MediaDeviceKind,
      label: 'Speaker',
      toJSON: () => ({}),
    },
  ]);
  const mediaDevices = {
    getUserMedia,
    enumerateDevices,
    ...options?.mediaDevices,
  } as Pick<MediaDevices, 'getUserMedia' | 'enumerateDevices'>;
  const api: TalkApiClient = {
    start: jest.fn(async () => START_RESULT),
    status: jest.fn(async () => TALKING_STATUS),
    stop: jest.fn(async () => true),
    ...options?.api,
  };
  const push: TalkPushAdapter = {
    publish: jest.fn(async () => 'active' as const),
    destroy: jest.fn(),
    ...options?.push,
  };
  const lifecycle = options?.lifecycle || new FakeLifecycle();
  const bestEffortUnloadStop = jest.fn();
  const talk = useTalk({
    api,
    mediaDevices,
    createPushAdapter: () => push,
    lifecycle,
    bestEffortUnloadStop,
    now: () => Date.now(),
    setTimeoutImpl: (handler, delay) => setTimeout(handler, delay),
    clearTimeoutImpl: (handle) => clearTimeout(handle),
    requestingPollIntervalMs: options?.requestingPollIntervalMs ?? 100,
    talkingHeartbeatIntervalMs: options?.talkingHeartbeatIntervalMs ?? 60_000,
    statusRequestTimeoutMs: options?.statusRequestTimeoutMs ?? 1000,
    stopTimeoutMs: options?.stopTimeoutMs ?? 500,
  });
  return {
    talk,
    api,
    push,
    lifecycle,
    mediaDevices,
    streams,
    bestEffortUnloadStop,
  };
}

describe('useTalk microphone and start contract', () => {
  beforeEach(() => {
    jest.useFakeTimers('modern');
    jest.setSystemTime(new Date('2026-08-30T00:00:00Z'));
  });

  afterEach(() => {
    jest.runOnlyPendingTimers();
    jest.useRealTimers();
  });

  it('acquires permission, enumerates, selects and reacquires before backend start', async () => {
    const { talk, api, push, mediaDevices, streams } = createHarness();

    await talk.start(SOURCE);

    expect(mediaDevices.getUserMedia).toHaveBeenNthCalledWith(1, { audio: true });
    expect(mediaDevices.enumerateDevices).toHaveBeenCalledTimes(1);
    expect(mediaDevices.getUserMedia).toHaveBeenNthCalledWith(2, {
      audio: { deviceId: { exact: 'mic-1' } },
    });
    expect(streams[0].track.stop).toHaveBeenCalledTimes(1);
    expect(api.start).toHaveBeenCalledWith(SOURCE);
    expect(push.publish).toHaveBeenCalledWith(
      START_RESULT.publishUrl,
      streams[1],
      expect.objectContaining({ onConnectionLost: expect.any(Function) }),
    );
    expect(api.status).toHaveBeenCalledWith('session-1', expect.any(AbortSignal));
    expect(talk.state.value).toBe('talking');
    expect(talk.audioInputs.value).toEqual([
      { deviceId: 'mic-1', groupId: 'group-1', label: 'Desk microphone' },
    ]);
    expect(talk.selectedAudioInputId.value).toBe('mic-1');
    expect(JSON.stringify(talk)).not.toContain('private-token');
    expect(JSON.stringify(talk)).not.toContain('publishUrl');
  });

  it('does not create a backend session when microphone permission is denied', async () => {
    const denied = new DOMException('browser-specific details', 'NotAllowedError');
    const { talk, api } = createHarness({
      mediaDevices: { getUserMedia: jest.fn(async () => Promise.reject(denied)) },
    });

    await talk.start(SOURCE);

    expect(api.start).not.toHaveBeenCalled();
    expect(talk.state.value).toBe('failed');
    expect(talk.error.value).toEqual({ reason: 'microphone-denied' });
    expect(String(talk.error.value)).not.toContain('browser-specific');
  });

  it('keeps every non-Ok status requesting even when both barriers are ready', async () => {
    const statuses: BroadcastStatusResult[] = [
      { ...TALKING_STATUS, status: 'Ready', deviceReady: false },
      { ...TALKING_STATUS, status: 'WaiteInvite' },
      { ...TALKING_STATUS, status: 'WaitingInvite' },
      { ...TALKING_STATUS, status: 'Starting' },
      { ...TALKING_STATUS, status: 'Ok', publishReady: false },
      TALKING_STATUS,
    ];
    const { talk } = createHarness({
      api: { status: jest.fn(async () => statuses.shift() as BroadcastStatusResult) },
    });

    await talk.start(SOURCE);
    expect(talk.state.value).toBe('requesting');
    for (let index = 0; index < 4; index += 1) {
      await advanceTime(100);
      expect(talk.state.value).toBe('requesting');
    }
    await advanceTime(100);
    expect(talk.state.value).toBe('talking');
  });
});

describe('useTalk error mapping and ownership fences', () => {
  beforeEach(() => {
    jest.useFakeTimers('modern');
    jest.setSystemTime(new Date('2026-08-30T00:00:00Z'));
  });

  afterEach(() => {
    jest.runOnlyPendingTimers();
    jest.useRealTimers();
  });

  it.each([
    ['109_001_001', 'noAnswer', 'device-no-answer'],
    ['109001002', 'failed', 'device-rejected'],
    ['109002001', 'failed', 'capability-unavailable'],
    ['109002002', 'failed', 'session-conflict'],
    ['109002003', 'failed', 'media-unavailable'],
    ['109002004', 'failed', 'preview-required'],
    ['109002005', 'failed', 'publish-token-expired'],
  ])(
    'maps terminal status code %s without parsing backend messages',
    async (code, state, reason) => {
      const { talk } = createHarness({
        api: {
          status: jest.fn(
            async (): Promise<BroadcastStatusResult> => ({
              ...TALKING_STATUS,
              status: 'Failed',
              errorCode: code,
              errorMsg: 'token=must-not-surface',
            }),
          ),
        },
      });

      await talk.start(SOURCE);

      expect(talk.state.value).toBe(state);
      expect(talk.error.value).toEqual({ reason, code: code.replace(/_/g, '') });
      expect(JSON.stringify(talk.error.value)).not.toContain('must-not-surface');
    },
  );

  it('silently resets only the exact owned session for 109002006', async () => {
    const { talk, api } = createHarness({
      api: {
        status: jest.fn(async () =>
          Promise.reject(new BroadcastApiError('business', '109_002_006')),
        ),
      },
    });

    await talk.start(SOURCE);

    expect(talk.state.value).toBe('idle');
    expect(talk.error.value).toBeNull();
    expect(api.stop).toHaveBeenCalledWith(
      { ...SOURCE, sessionId: 'session-1' },
      expect.any(AbortSignal),
    );
  });

  it('fails closed on a malformed status body instead of silently treating it as stale', async () => {
    const { talk } = createHarness({
      api: {
        status: jest.fn(
          async () =>
            ({ ...TALKING_STATUS, publishReady: 'yes' } as unknown as BroadcastStatusResult),
        ),
      },
    });

    await talk.start(SOURCE);

    expect(talk.state.value).toBe('failed');
    expect(talk.error.value).toEqual({ reason: 'request-failed' });
  });

  it('maps a start transport failure to a request error rather than a publish error', async () => {
    const { talk } = createHarness({
      api: {
        start: jest.fn(async () => Promise.reject(new BroadcastApiError('network'))),
      },
    });

    await talk.start(SOURCE);

    expect(talk.state.value).toBe('failed');
    expect(talk.error.value).toEqual({ reason: 'request-failed' });
  });

  it('exact-stops a malformed start result when it still contains a usable session id', async () => {
    const { talk, api, push } = createHarness({
      api: {
        start: jest.fn(async () => ({ ...START_RESULT, publishUrl: '' })),
      },
    });

    await talk.start(SOURCE);

    expect(api.stop).toHaveBeenCalledWith(
      { ...SOURCE, sessionId: 'session-1' },
      expect.any(AbortSignal),
    );
    expect(push.publish).not.toHaveBeenCalled();
    expect(talk.state.value).toBe('failed');
    expect(talk.error.value).toEqual({ reason: 'request-failed' });
  });

  it('stops a microphone result that arrives after release', async () => {
    const permission = new Deferred<MediaStream>();
    const staleStream = new FakeStream();
    const { talk, api } = createHarness({
      mediaDevices: { getUserMedia: jest.fn(() => permission.promise) },
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    const stopping = talk.stop();
    permission.resolve(staleStream as unknown as MediaStream);
    await starting;
    await stopping;

    expect(staleStream.track.stop).toHaveBeenCalledTimes(1);
    expect(api.start).not.toHaveBeenCalled();
    expect(talk.state.value).toBe('idle');
  });

  it('stops the permission stream when enumeration completes after release', async () => {
    const enumeration = new Deferred<MediaDeviceInfo[]>();
    const permissionStream = new FakeStream();
    const { talk, api } = createHarness({
      mediaDevices: {
        getUserMedia: jest.fn(async () => permissionStream as unknown as MediaStream),
        enumerateDevices: jest.fn(() => enumeration.promise),
      },
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    const stopping = talk.stop();
    enumeration.resolve([]);
    await starting;
    await stopping;

    expect(permissionStream.track.stop).toHaveBeenCalledTimes(1);
    expect(api.start).not.toHaveBeenCalled();
  });

  it('stops both streams when selected-device reacquisition completes after release', async () => {
    const selected = new Deferred<MediaStream>();
    const permissionStream = new FakeStream();
    const selectedStream = new FakeStream();
    const getUserMedia = jest
      .fn()
      .mockResolvedValueOnce(permissionStream as unknown as MediaStream)
      .mockImplementationOnce(() => selected.promise);
    const { talk, api } = createHarness({ mediaDevices: { getUserMedia } });

    const starting = talk.start(SOURCE);
    await flushPromises();
    const stopping = talk.stop();
    selected.resolve(selectedStream as unknown as MediaStream);
    await starting;
    await stopping;

    expect(permissionStream.track.stop).toHaveBeenCalledTimes(1);
    expect(selectedStream.track.stop).toHaveBeenCalledTimes(1);
    expect(api.start).not.toHaveBeenCalled();
  });

  it('sends an exact stop when a stale start response creates a session after release', async () => {
    const startResponse = new Deferred<BroadcastStartResult>();
    const { talk, api, push } = createHarness({
      api: { start: jest.fn(() => startResponse.promise) },
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    const stopping = talk.stop();
    startResponse.resolve(START_RESULT);
    await starting;
    await stopping;

    expect(api.stop).toHaveBeenCalledWith(
      { ...SOURCE, sessionId: 'session-1' },
      expect.any(AbortSignal),
    );
    expect(push.publish).not.toHaveBeenCalled();
    expect(talk.state.value).toBe('idle');
  });

  it('ignores a stale SDP result after release and preserves stop-before-destroy ordering', async () => {
    const exchange = new Deferred<'active' | 'stale'>();
    const stop = new Deferred<boolean>();
    const order: string[] = [];
    const { talk, api, push } = createHarness({
      api: {
        stop: jest.fn(() => {
          order.push('stop');
          return stop.promise;
        }),
      },
      push: {
        publish: jest.fn(() => exchange.promise),
        destroy: jest.fn(() => order.push('destroy')),
      },
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    expect(JSON.stringify(talk)).not.toContain('private-token');
    expect(JSON.stringify(talk)).not.toContain('publishUrl');
    const stopping = talk.stop();
    expect(api.stop).toHaveBeenCalledTimes(1);
    expect(push.destroy).not.toHaveBeenCalled();
    stop.resolve(true);
    await stopping;
    exchange.resolve('stale');
    await starting;

    expect(order).toEqual(['stop', 'destroy']);
    expect(talk.state.value).toBe('idle');
  });

  it('performs a final authoritative status read after a slow SDP exchange crosses the wait bound', async () => {
    const exchange = new Deferred<'active' | 'stale'>();
    const status = jest.fn(
      async (): Promise<BroadcastStatusResult> => ({
        ...TALKING_STATUS,
        status: 'Failed',
        errorCode: '109_002_005',
      }),
    );
    const { talk } = createHarness({
      api: {
        start: jest.fn(async () => ({ ...START_RESULT, waitInviteTimeoutSeconds: 1 })),
        status,
      },
      push: { publish: jest.fn(() => exchange.promise) },
      statusRequestTimeoutMs: 100,
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    jest.setSystemTime(new Date('2026-08-30T00:00:02Z'));
    exchange.resolve('active');
    await starting;

    expect(status).toHaveBeenCalledTimes(1);
    expect(talk.state.value).toBe('failed');
    expect(talk.error.value).toEqual({
      reason: 'publish-token-expired',
      code: '109002005',
    });
  });

  it('bounds a never-settling SDP exchange and finishes exact cleanup without an external release', async () => {
    const exchange = new Deferred<'active' | 'stale'>();
    const status = jest.fn(
      async (): Promise<BroadcastStatusResult> => ({
        ...TALKING_STATUS,
        status: 'Failed',
        errorCode: '109_001_001',
      }),
    );
    const { talk, api, push, streams } = createHarness({
      api: {
        start: jest.fn(async () => ({ ...START_RESULT, waitInviteTimeoutSeconds: 1 })),
        status,
      },
      push: { publish: jest.fn(() => exchange.promise) },
      statusRequestTimeoutMs: 100,
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    await advanceTime(999);
    expect(push.destroy).not.toHaveBeenCalled();

    await advanceTime(1);
    await starting;

    expect(push.destroy).toHaveBeenCalledTimes(1);
    expect(status).toHaveBeenCalledTimes(1);
    expect(api.stop).toHaveBeenCalledWith(
      { ...SOURCE, sessionId: 'session-1' },
      expect.any(AbortSignal),
    );
    expect(streams[1].track.stop).toHaveBeenCalledTimes(1);
    expect(talk.state.value).toBe('noAnswer');
    expect(talk.error.value).toEqual({ reason: 'device-no-answer', code: '109001001' });

    exchange.resolve('active');
    await flushPromises();
    await advanceTime(5 * 60_000);
    expect(talk.state.value).toBe('noAnswer');
    expect(status).toHaveBeenCalledTimes(1);
    expect(api.stop).toHaveBeenCalledTimes(1);
  });

  it('ignores an old status result after the exact session was released', async () => {
    const status = new Deferred<BroadcastStatusResult>();
    const { talk } = createHarness({ api: { status: jest.fn(() => status.promise) } });

    const starting = talk.start(SOURCE);
    await flushPromises();
    await talk.stop();
    status.resolve(TALKING_STATUS);
    await starting;

    expect(talk.state.value).toBe('idle');
  });

  it('coalesces duplicate starts and duplicate stops', async () => {
    const startResponse = new Deferred<BroadcastStartResult>();
    const stopResponse = new Deferred<boolean>();
    const { talk, api } = createHarness({
      api: {
        start: jest.fn(() => startResponse.promise),
        stop: jest.fn(() => stopResponse.promise),
      },
    });

    const firstStart = talk.start(SOURCE);
    const secondStart = talk.start(SOURCE);
    expect(api.start).toHaveBeenCalledTimes(0);
    await flushPromises();
    expect(api.start).toHaveBeenCalledTimes(1);
    startResponse.resolve(START_RESULT);
    await Promise.all([firstStart, secondStart]);

    const firstStop = talk.stop();
    const secondStop = talk.stop();
    expect(api.stop).toHaveBeenCalledTimes(1);
    stopResponse.resolve(true);
    await Promise.all([firstStop, secondStop]);
    expect(api.stop).toHaveBeenCalledTimes(1);
  });

  it('allows a replacement start while the released permission request never settles', async () => {
    const firstPermission = new Deferred<MediaStream>();
    const replacementPermission = new FakeStream();
    const replacementSelected = new FakeStream();
    const getUserMedia = jest
      .fn()
      .mockImplementationOnce(() => firstPermission.promise)
      .mockResolvedValueOnce(replacementPermission as unknown as MediaStream)
      .mockResolvedValueOnce(replacementSelected as unknown as MediaStream);
    const { talk, api } = createHarness({ mediaDevices: { getUserMedia } });

    const firstStart = talk.start({
      deviceIdentification: 'device-old',
      channelIdentification: 'channel-old',
    });
    await flushPromises();
    await talk.stop();
    const replacementStart = talk.start(SOURCE);
    await flushPromises();

    expect(getUserMedia).toHaveBeenCalledTimes(3);
    expect(api.start).toHaveBeenCalledTimes(1);
    await replacementStart;
    expect(talk.state.value).toBe('talking');

    firstPermission.resolve(new FakeStream() as unknown as MediaStream);
    await firstStart;
    expect(api.start).toHaveBeenCalledTimes(1);
  });

  it('starts B before a released A start response arrives and exact-stops only late A', async () => {
    const firstResponse = new Deferred<BroadcastStartResult>();
    const replacementResult = {
      ...START_RESULT,
      sessionId: 'session-2',
      publishUrl: START_RESULT.publishUrl.replace('private-token', 'replacement-token'),
    };
    const start = jest
      .fn()
      .mockImplementationOnce(() => firstResponse.promise)
      .mockResolvedValueOnce(replacementResult);
    const status = jest.fn(async () => ({ ...TALKING_STATUS, sessionId: 'session-2' }));
    const { talk, api } = createHarness({ api: { start, status } });

    const firstStart = talk.start(SOURCE);
    await flushPromises();
    await talk.stop();
    const replacementStart = talk.start(SOURCE);
    await flushPromises();

    expect(start).toHaveBeenCalledTimes(2);
    await replacementStart;
    expect(talk.state.value).toBe('talking');

    firstResponse.resolve(START_RESULT);
    await firstStart;
    expect(api.stop).toHaveBeenCalledWith(
      { ...SOURCE, sessionId: 'session-1' },
      expect.any(AbortSignal),
    );
    expect(talk.state.value).toBe('talking');
  });
});

describe('useTalk polling and lifecycle cleanup', () => {
  beforeEach(() => {
    jest.useFakeTimers('modern');
    jest.setSystemTime(new Date('2026-08-30T00:00:00Z'));
  });

  afterEach(() => {
    jest.runOnlyPendingTimers();
    jest.useRealTimers();
  });

  it('keeps non-overlapping visible 60-second heartbeats beyond the five-minute TTL', async () => {
    const heartbeat = new Deferred<BroadcastStatusResult>();
    const status = jest
      .fn()
      .mockResolvedValueOnce(TALKING_STATUS)
      .mockImplementationOnce(() => heartbeat.promise)
      .mockResolvedValue(TALKING_STATUS);
    const { talk } = createHarness({ api: { status } });

    await talk.start(SOURCE);
    await advanceTime(60_000);
    expect(status).toHaveBeenCalledTimes(2);
    await advanceTime(500);
    expect(status).toHaveBeenCalledTimes(2);

    heartbeat.resolve({ ...TALKING_STATUS, elapsedSeconds: 60 });
    await flushPromises();
    for (let heartbeatIndex = 0; heartbeatIndex < 4; heartbeatIndex += 1) {
      await advanceTime(60_000);
    }
    expect(status).toHaveBeenCalledTimes(6);
    expect(talk.state.value).toBe('talking');
  });

  it('times out requesting within the server wait bound and cleans the exact session', async () => {
    const waiting = { ...TALKING_STATUS, status: 'Starting' as const };
    const { talk, api } = createHarness({
      api: {
        start: jest.fn(async () => ({ ...START_RESULT, waitInviteTimeoutSeconds: 1 })),
        status: jest.fn(async () => waiting),
      },
      requestingPollIntervalMs: 100,
      statusRequestTimeoutMs: 100,
    });

    await talk.start(SOURCE);
    for (let pollIndex = 0; pollIndex < 12; pollIndex += 1) {
      await advanceTime(100);
    }

    expect(talk.state.value).toBe('noAnswer');
    expect(talk.error.value).toEqual({ reason: 'device-no-answer', code: '109001001' });
    expect(api.stop).toHaveBeenCalledWith(
      { ...SOURCE, sessionId: 'session-1' },
      expect.any(AbortSignal),
    );
  });

  it('aborts a hung status request, never overlaps it and ignores its late success', async () => {
    const statusResponse = new Deferred<BroadcastStatusResult>();
    let statusSignal: AbortSignal | undefined;
    const status = jest.fn((_sessionId: string, signal?: AbortSignal) => {
      statusSignal = signal;
      return statusResponse.promise;
    });
    const { talk, api } = createHarness({
      api: { status },
      statusRequestTimeoutMs: 100,
      requestingPollIntervalMs: 50,
    });

    const starting = talk.start(SOURCE);
    await flushPromises();
    expect(status).toHaveBeenCalledTimes(1);
    expect(statusSignal?.aborted).toBe(false);
    await advanceTime(100);
    await starting;

    expect(statusSignal?.aborted).toBe(true);
    expect(status).toHaveBeenCalledTimes(1);
    expect(talk.state.value).toBe('failed');
    expect(talk.error.value).toEqual({ reason: 'request-failed' });
    expect(api.stop).toHaveBeenCalledTimes(1);

    statusResponse.resolve(TALKING_STATUS);
    await flushPromises();
    expect(talk.state.value).toBe('failed');
    expect(status).toHaveBeenCalledTimes(1);
  });

  it.each(['blur', 'visibilitychange'] as TalkLifecycleEvent[])(
    '%s ends PTT and visible/pageshow never auto-resumes it',
    async (event) => {
      const lifecycle = new FakeLifecycle();
      const { talk, api, mediaDevices } = createHarness({ lifecycle });
      await talk.start(SOURCE);
      if (event === 'visibilitychange') lifecycle.visible = false;

      lifecycle.emit(event);
      await flushPromises();
      expect(api.stop).toHaveBeenCalledTimes(1);
      expect(talk.state.value).toBe('idle');

      lifecycle.visible = true;
      lifecycle.emit('visibilitychange');
      lifecycle.emit('pageshow');
      await flushPromises();
      expect(api.start).toHaveBeenCalledTimes(1);
      expect(mediaDevices.getUserMedia).toHaveBeenCalledTimes(2);
      expect(talk.state.value).toBe('idle');
    },
  );

  it.each(['stop', 'channelChanged', 'playbackInterrupted', 'dispose'] as const)(
    '%s converges on the same exact bounded cleanup',
    async (entry) => {
      const { talk, api, push, streams } = createHarness();
      await talk.start(SOURCE);

      await talk[entry]();

      expect(api.stop).toHaveBeenCalledWith(
        { ...SOURCE, sessionId: 'session-1' },
        expect.any(AbortSignal),
      );
      expect(push.destroy).toHaveBeenCalledTimes(1);
      expect(streams[1].track.stop).toHaveBeenCalled();
      expect(talk.state.value).toBe('idle');
    },
  );

  it('bounds a hung stop before closing the peer and microphone', async () => {
    const stopResponse = new Deferred<boolean>();
    const order: string[] = [];
    const { talk, streams } = createHarness({
      api: {
        stop: jest.fn(() => {
          order.push('stop');
          return stopResponse.promise;
        }),
      },
      push: { destroy: jest.fn(() => order.push('destroy')) },
      stopTimeoutMs: 500,
    });
    await talk.start(SOURCE);

    const stopping = talk.stop();
    expect(order).toEqual(['stop']);
    expect(streams[1].track.stop).not.toHaveBeenCalled();
    await advanceTime(499);
    expect(order).toEqual(['stop']);
    await advanceTime(1);
    await stopping;

    expect(order).toEqual(['stop', 'destroy']);
    expect(streams[1].track.stop).toHaveBeenCalled();
  });

  it('still closes the microphone when an injected push destroy throws', async () => {
    const { talk, streams } = createHarness({
      push: {
        destroy: jest.fn(() => {
          throw new Error('adapter-specific detail');
        }),
      },
    });
    await talk.start(SOURCE);

    await expect(talk.stop()).resolves.toBeUndefined();

    expect(streams[1].track.stop).toHaveBeenCalled();
    expect(talk.state.value).toBe('idle');
  });

  it('beforeunload sends an exact best-effort request in addition to normal cleanup', async () => {
    const lifecycle = new FakeLifecycle();
    const { talk, bestEffortUnloadStop, api } = createHarness({ lifecycle });
    await talk.start(SOURCE);

    lifecycle.emit('beforeunload');
    await flushPromises();

    expect(bestEffortUnloadStop).toHaveBeenCalledWith({
      ...SOURCE,
      sessionId: 'session-1',
    });
    expect(api.stop).toHaveBeenCalledTimes(1);
    expect(talk.state.value).toBe('idle');
  });
});
