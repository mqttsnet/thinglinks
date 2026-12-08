import {
  getCurrentInstance,
  onBeforeUnmount,
  ref,
  shallowRef,
  type Ref,
  type ShallowRef,
} from 'vue';
import {
  BroadcastApiError,
  broadcastStart,
  broadcastStatus,
  broadcastStop,
  normalizeBroadcastCode,
} from '/@/api/video/stream/broadcast';
import { broadcastStopOnUnload } from '/@/api/video/stream/broadcastUnload';
import type {
  BroadcastStartParams,
  BroadcastStartResult,
  BroadcastStatusResult,
  BroadcastStopParams,
} from '/@/api/video/stream/model/broadcastModel';
import {
  TalkPushExchange,
  type TalkPushExchangeHooks,
  type TalkPushResult,
} from './talkPushExchange';

export type TalkState = 'idle' | 'requesting' | 'talking' | 'noAnswer' | 'failed';

export type TalkErrorReason =
  | 'microphone-denied'
  | 'microphone-unavailable'
  | 'device-no-answer'
  | 'device-rejected'
  | 'capability-unavailable'
  | 'session-conflict'
  | 'media-unavailable'
  | 'preview-required'
  | 'publish-token-expired'
  | 'publish-failed'
  | 'request-failed';

export type TalkDisabledReason =
  | 'unsupported-channel'
  | 'protocol-no-talk'
  | 'preview-not-playing'
  | 'media-not-ready';

export interface TalkUserError {
  reason: TalkErrorReason;
  code?: string;
}

export interface TalkAudioInput {
  deviceId: string;
  groupId: string;
  label: string;
}

export interface TalkApiClient {
  start(params: BroadcastStartParams): Promise<BroadcastStartResult>;
  status(sessionId: string, signal?: AbortSignal): Promise<BroadcastStatusResult>;
  stop(params: BroadcastStopParams, signal?: AbortSignal): Promise<boolean>;
}

export interface TalkPushAdapter {
  publish(
    publishUrl: string,
    stream: MediaStream,
    hooks?: TalkPushExchangeHooks,
  ): Promise<TalkPushResult>;
  destroy(): void;
}

export type TalkLifecycleEvent = 'blur' | 'visibilitychange' | 'pageshow' | 'beforeunload';

export interface TalkLifecycleSource {
  isVisible(): boolean;
  addEventListener(type: TalkLifecycleEvent, listener: () => void): () => void;
}

type TalkTimerHandle = ReturnType<typeof setTimeout>;

export interface UseTalkDependencies {
  api?: TalkApiClient;
  mediaDevices?: Pick<MediaDevices, 'getUserMedia' | 'enumerateDevices'>;
  createPushAdapter?: () => TalkPushAdapter;
  lifecycle?: TalkLifecycleSource;
  bestEffortUnloadStop?: (params: BroadcastStopParams) => void;
  now?: () => number;
  setTimeoutImpl?: (handler: () => void, delay: number) => TalkTimerHandle;
  clearTimeoutImpl?: (handle: TalkTimerHandle) => void;
  requestingPollIntervalMs?: number;
  talkingHeartbeatIntervalMs?: number;
  statusRequestTimeoutMs?: number;
  stopTimeoutMs?: number;
}

export interface UseTalkResult {
  state: Ref<TalkState>;
  elapsed: Ref<number>;
  error: ShallowRef<TalkUserError | null>;
  disabledReason: Ref<TalkDisabledReason | null>;
  audioInputs: Ref<TalkAudioInput[]>;
  selectedAudioInputId: Ref<string>;
  setDisabledReason(reason: TalkDisabledReason | null): void;
  selectAudioInput(deviceId: string): void;
  start(source: BroadcastStartParams): Promise<void>;
  stop(): Promise<void>;
  channelChanged(): Promise<void>;
  playbackInterrupted(): Promise<void>;
  dispose(): Promise<void>;
}

interface TalkAttempt {
  generation: number;
  startOperation: TalkStartOperation;
  releaseRequested: boolean;
  stream?: MediaStream;
  session?: BroadcastStopParams;
  push?: TalkPushAdapter;
  pushDestroyed: boolean;
  requestDeadline: number;
  pollTimer?: TalkTimerHandle;
  elapsedTimer?: TalkTimerHandle;
  cleanupPromise?: Promise<void>;
}

interface TalkStartOperation {
  releaseRequested: boolean;
  promise?: Promise<void>;
}

interface DeadlineResult<T> {
  value?: T;
  error?: unknown;
  timedOut: boolean;
}

const DEFAULT_REQUESTING_POLL_MS = 500;
const DEFAULT_TALKING_HEARTBEAT_MS = 60_000;
const DEFAULT_STATUS_TIMEOUT_MS = 5000;
const DEFAULT_STOP_TIMEOUT_MS = 3000;
const MAX_PUBLISH_WAIT_MS = 60_000;
const MAX_HEARTBEAT_WINDOW_MS = 240_000;

class SafeTalkError extends Error {
  readonly reason: TalkErrorReason;

  constructor(reason: TalkErrorReason) {
    super(`Talk failed: ${reason}`);
    this.name = 'SafeTalkError';
    this.reason = reason;
  }
}

function clamp(value: number, minimum: number, maximum: number): number {
  if (!Number.isFinite(value)) return minimum;
  return Math.min(maximum, Math.max(minimum, Math.floor(value)));
}

function stopTracks(stream?: MediaStream): void {
  if (!stream) return;
  const stopped = new Set<MediaStreamTrack>();
  for (const track of stream.getTracks()) {
    if (stopped.has(track)) continue;
    stopped.add(track);
    try {
      track.stop();
    } catch (_error) {
      // Continue stopping the remaining owned tracks.
    }
  }
}

function isNonBlankString(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0;
}

function isPermissionDenied(error: unknown): boolean {
  return !!error && typeof error === 'object' && Reflect.get(error, 'name') === 'NotAllowedError';
}

function isValidStartResult(value: BroadcastStartResult): boolean {
  return (
    !!value &&
    isNonBlankString(value.sessionId) &&
    isNonBlankString(value.mediaIdentification) &&
    isNonBlankString(value.publishUrl) &&
    value.app === 'talk' &&
    isNonBlankString(value.stream) &&
    Number.isFinite(value.waitInviteTimeoutSeconds) &&
    value.waitInviteTimeoutSeconds > 0
  );
}

function isValidStatusResult(value: BroadcastStatusResult): boolean {
  return (
    !!value &&
    isNonBlankString(value.sessionId) &&
    isNonBlankString(value.status) &&
    typeof value.publishReady === 'boolean' &&
    typeof value.deviceReady === 'boolean' &&
    Number.isFinite(value.elapsedSeconds)
  );
}

function errorForCode(code: string | undefined): TalkUserError {
  switch (code) {
    case '109001001':
      return { reason: 'device-no-answer', code };
    case '109001002':
      return { reason: 'device-rejected', code };
    case '109002001':
      return { reason: 'capability-unavailable', code };
    case '109002002':
      return { reason: 'session-conflict', code };
    case '109002003':
      return { reason: 'media-unavailable', code };
    case '109002004':
      return { reason: 'preview-required', code };
    case '109002005':
      return { reason: 'publish-token-expired', code };
    default:
      return code ? { reason: 'request-failed', code } : { reason: 'request-failed' };
  }
}

function createUnavailableMediaDevices(): Pick<MediaDevices, 'getUserMedia' | 'enumerateDevices'> {
  return {
    getUserMedia: async () => Promise.reject(new SafeTalkError('microphone-unavailable')),
    enumerateDevices: async () => [],
  } as Pick<MediaDevices, 'getUserMedia' | 'enumerateDevices'>;
}

function createBrowserLifecycleSource(): TalkLifecycleSource {
  return {
    isVisible: () => typeof document === 'undefined' || document.visibilityState !== 'hidden',
    addEventListener: (type, listener) => {
      const target =
        type === 'visibilitychange'
          ? typeof document === 'undefined'
            ? undefined
            : document
          : typeof window === 'undefined'
          ? undefined
          : window;
      if (!target) return () => undefined;
      target.addEventListener(type, listener);
      return () => target.removeEventListener(type, listener);
    },
  };
}

export function useTalk(dependencies: UseTalkDependencies = {}): UseTalkResult {
  const api: TalkApiClient = dependencies.api || {
    start: broadcastStart,
    status: broadcastStatus,
    stop: broadcastStop,
  };
  const mediaDevices =
    dependencies.mediaDevices ||
    (typeof navigator !== 'undefined' && navigator.mediaDevices
      ? navigator.mediaDevices
      : createUnavailableMediaDevices());
  const createPushAdapter = dependencies.createPushAdapter || (() => new TalkPushExchange());
  const lifecycle = dependencies.lifecycle || createBrowserLifecycleSource();
  const bestEffortUnloadStop = dependencies.bestEffortUnloadStop || broadcastStopOnUnload;
  const now = dependencies.now || Date.now;
  const setTimer = dependencies.setTimeoutImpl || setTimeout;
  const clearTimer = dependencies.clearTimeoutImpl || clearTimeout;
  const requestingPollIntervalMs = clamp(
    dependencies.requestingPollIntervalMs ?? DEFAULT_REQUESTING_POLL_MS,
    50,
    2000,
  );
  const statusRequestTimeoutMs = clamp(
    dependencies.statusRequestTimeoutMs ?? DEFAULT_STATUS_TIMEOUT_MS,
    100,
    30_000,
  );
  const heartbeatMaximum = Math.max(1000, MAX_HEARTBEAT_WINDOW_MS - statusRequestTimeoutMs);
  const talkingHeartbeatIntervalMs = clamp(
    dependencies.talkingHeartbeatIntervalMs ?? DEFAULT_TALKING_HEARTBEAT_MS,
    1000,
    heartbeatMaximum,
  );
  const stopTimeoutMs = clamp(dependencies.stopTimeoutMs ?? DEFAULT_STOP_TIMEOUT_MS, 100, 30_000);

  const state = ref<TalkState>('idle');
  const elapsed = ref(0);
  const error = shallowRef<TalkUserError | null>(null);
  const disabledReason = ref<TalkDisabledReason | null>(null);
  const audioInputs = ref<TalkAudioInput[]>([]);
  const selectedAudioInputId = ref('');

  let generation = 0;
  let currentAttempt: TalkAttempt | undefined;
  let startOperation: TalkStartOperation | undefined;
  let activeCleanupPromise: Promise<void> | undefined;
  let staleCleanupPromise: Promise<void> | undefined;
  let disposed = false;
  const staleSessions = new Map<string, BroadcastStopParams>();
  const removeLifecycleListeners: Array<() => void> = [];

  function setDisabledReason(reason: TalkDisabledReason | null): void {
    disabledReason.value = reason;
  }

  function selectAudioInput(deviceId: string): void {
    if (!audioInputs.value.some((input) => input.deviceId === deviceId)) return;
    selectedAudioInputId.value = deviceId;
  }

  function isCurrent(attempt: TalkAttempt): boolean {
    return (
      currentAttempt === attempt && generation === attempt.generation && !attempt.releaseRequested
    );
  }

  function clearAttemptTimers(attempt: TalkAttempt): void {
    if (attempt.pollTimer) clearTimer(attempt.pollTimer);
    if (attempt.elapsedTimer) clearTimer(attempt.elapsedTimer);
    attempt.pollTimer = undefined;
    attempt.elapsedTimer = undefined;
  }

  function destroyAttemptPush(attempt: TalkAttempt): void {
    if (attempt.pushDestroyed) return;
    attempt.pushDestroyed = true;
    try {
      attempt.push?.destroy();
    } catch (_error) {
      // A broken adapter must not keep the microphone alive or block exact backend cleanup.
    }
  }

  async function withDeadline<T>(
    request: (signal: AbortSignal) => Promise<T>,
    timeoutMs: number,
  ): Promise<DeadlineResult<T>> {
    const controller = new AbortController();
    let timedOut = false;
    let operation: Promise<DeadlineResult<T>>;
    try {
      operation = Promise.resolve(request(controller.signal)).then(
        (value) => ({ value, timedOut: false }),
        (requestError) => ({ error: requestError, timedOut }),
      );
    } catch (requestError) {
      return { error: requestError, timedOut: false };
    }
    let timer: TalkTimerHandle | undefined;
    const timeout = new Promise<DeadlineResult<T>>((resolve) => {
      timer = setTimer(() => {
        timedOut = true;
        controller.abort();
        resolve({ timedOut: true });
      }, timeoutMs);
    });
    const result = await Promise.race([operation, timeout]);
    if (timer) clearTimer(timer);
    return result;
  }

  async function publishWithDeadline(
    attempt: TalkAttempt,
    publishUrl: string,
    stream: MediaStream,
    timeoutMs: number,
  ): Promise<DeadlineResult<TalkPushResult>> {
    let timedOut = false;
    let operation: Promise<DeadlineResult<TalkPushResult>>;
    try {
      operation = Promise.resolve(
        attempt.push?.publish(publishUrl, stream, {
          onConnectionLost: () => {
            if (isCurrent(attempt)) {
              void releaseAttempt(attempt, 'failed', { reason: 'publish-failed' });
            }
          },
        }) as Promise<TalkPushResult>,
      ).then(
        (value) => ({ value, timedOut: false }),
        (publishError) => ({ error: publishError, timedOut }),
      );
    } catch (publishError) {
      return { error: publishError, timedOut: false };
    }
    let timer: TalkTimerHandle | undefined;
    const timeout = new Promise<DeadlineResult<TalkPushResult>>((resolve) => {
      timer = setTimer(() => {
        timedOut = true;
        destroyAttemptPush(attempt);
        resolve({ timedOut: true });
      }, timeoutMs);
    });
    const result = await Promise.race([operation, timeout]);
    if (timer) clearTimer(timer);
    return result;
  }

  function stopWasAcknowledged(result: DeadlineResult<boolean>): boolean {
    if (result.timedOut) return false;
    if (result.value === true) return true;
    return (
      result.error instanceof BroadcastApiError &&
      normalizeBroadcastCode(result.error.code) === '109002006'
    );
  }

  async function stopExact(session: BroadcastStopParams): Promise<boolean> {
    const result = await withDeadline((signal) => api.stop(session, signal), stopTimeoutMs);
    const acknowledged = stopWasAcknowledged(result);
    if (acknowledged) staleSessions.delete(session.sessionId);
    else staleSessions.set(session.sessionId, session);
    return acknowledged;
  }

  function cleanupAttempt(attempt: TalkAttempt): Promise<void> {
    if (attempt.cleanupPromise) return attempt.cleanupPromise;
    attempt.startOperation.releaseRequested = true;
    attempt.releaseRequested = true;
    clearAttemptTimers(attempt);
    const cleanup = (async () => {
      try {
        if (attempt.session) await stopExact(attempt.session);
      } finally {
        destroyAttemptPush(attempt);
        stopTracks(attempt.stream);
        attempt.stream = undefined;
        attempt.push = undefined;
        if (currentAttempt === attempt) currentAttempt = undefined;
      }
    })().catch(() => undefined);
    attempt.cleanupPromise = cleanup;
    activeCleanupPromise = cleanup;
    void cleanup.finally(() => {
      if (activeCleanupPromise === cleanup) activeCleanupPromise = undefined;
    });
    return cleanup;
  }

  function finishStaleCleanup(): Promise<void> {
    if (staleCleanupPromise) return staleCleanupPromise;
    const sessions = [...staleSessions.values()];
    if (!sessions.length) return Promise.resolve();
    const cleanup = Promise.all(sessions.map((session) => stopExact(session)))
      .then(() => undefined)
      .catch(() => undefined);
    staleCleanupPromise = cleanup;
    void cleanup.finally(() => {
      if (staleCleanupPromise === cleanup) staleCleanupPromise = undefined;
    });
    return cleanup;
  }

  async function releaseAttempt(
    attempt: TalkAttempt,
    nextState: TalkState,
    nextError: TalkUserError | null,
  ): Promise<void> {
    if (currentAttempt === attempt && generation === attempt.generation) {
      state.value = nextState;
      error.value = nextError;
    }
    await cleanupAttempt(attempt);
  }

  async function applyCodeFailure(attempt: TalkAttempt, rawCode: unknown): Promise<void> {
    const code = normalizeBroadcastCode(rawCode);
    if (code === '109002006') {
      await releaseAttempt(attempt, 'idle', null);
      return;
    }
    const nextError = errorForCode(code);
    await releaseAttempt(
      attempt,
      nextError.reason === 'device-no-answer' ? 'noAnswer' : 'failed',
      nextError,
    );
  }

  async function finishPublishTimeout(attempt: TalkAttempt): Promise<void> {
    if (!isCurrent(attempt) || !attempt.session) return;
    const result = await withDeadline(
      (signal) => api.status(attempt.session?.sessionId as string, signal),
      statusRequestTimeoutMs,
    );
    if (!isCurrent(attempt)) return;
    if (result.error instanceof BroadcastApiError && result.error.code) {
      await applyCodeFailure(attempt, result.error.code);
      return;
    }
    const status = result.value;
    if (!result.timedOut && !result.error && status && isValidStatusResult(status)) {
      if (status.sessionId !== attempt.session.sessionId) {
        await releaseAttempt(attempt, 'idle', null);
        return;
      }
      if (status.status === 'Failed') {
        await applyCodeFailure(attempt, status.errorCode);
        return;
      }
      if (status.status === 'Ended') {
        await releaseAttempt(attempt, 'idle', null);
        return;
      }
    }
    await releaseAttempt(attempt, 'failed', { reason: 'publish-failed' });
  }

  function scheduleElapsed(attempt: TalkAttempt): void {
    if (!isCurrent(attempt) || state.value !== 'talking' || !lifecycle.isVisible()) return;
    if (attempt.elapsedTimer) clearTimer(attempt.elapsedTimer);
    attempt.elapsedTimer = setTimer(() => {
      attempt.elapsedTimer = undefined;
      if (!isCurrent(attempt) || state.value !== 'talking' || !lifecycle.isVisible()) return;
      elapsed.value += 1;
      scheduleElapsed(attempt);
    }, 1000);
  }

  function schedulePoll(attempt: TalkAttempt, delay: number): void {
    if (!isCurrent(attempt) || !lifecycle.isVisible()) return;
    if (attempt.pollTimer) clearTimer(attempt.pollTimer);
    attempt.pollTimer = setTimer(() => {
      attempt.pollTimer = undefined;
      void pollStatus(attempt);
    }, delay);
  }

  async function handleStatus(attempt: TalkAttempt, status: BroadcastStatusResult): Promise<void> {
    if (!isValidStatusResult(status)) {
      await releaseAttempt(attempt, 'failed', { reason: 'request-failed' });
      return;
    }
    if (status.sessionId !== attempt.session?.sessionId) {
      await releaseAttempt(attempt, 'idle', null);
      return;
    }
    elapsed.value = Math.max(0, Math.floor(status.elapsedSeconds));
    const code = normalizeBroadcastCode(status.errorCode);
    if (status.status === 'Failed') {
      await applyCodeFailure(attempt, code);
      return;
    }
    if (status.status === 'Ended') {
      await releaseAttempt(attempt, 'idle', null);
      return;
    }
    if (status.status === 'Ok' && status.publishReady && status.deviceReady) {
      state.value = 'talking';
      error.value = null;
      scheduleElapsed(attempt);
      return;
    }
    state.value = 'requesting';
    error.value = null;
  }

  async function pollStatus(attempt: TalkAttempt): Promise<void> {
    if (!isCurrent(attempt) || !attempt.session || !lifecycle.isVisible()) return;

    const result = await withDeadline(
      (signal) => api.status(attempt.session?.sessionId as string, signal),
      statusRequestTimeoutMs,
    );
    if (!isCurrent(attempt)) return;
    if (result.error || result.timedOut || !result.value) {
      if (result.error instanceof BroadcastApiError && result.error.code) {
        await applyCodeFailure(attempt, result.error.code);
      } else {
        await releaseAttempt(attempt, 'failed', { reason: 'request-failed' });
      }
      return;
    }

    await handleStatus(attempt, result.value);
    if (!isCurrent(attempt)) return;
    if (state.value === 'requesting') {
      const remaining = attempt.requestDeadline - now();
      if (remaining <= 0) {
        await releaseAttempt(attempt, 'noAnswer', {
          reason: 'device-no-answer',
          code: '109001001',
        });
        return;
      }
      schedulePoll(attempt, Math.min(requestingPollIntervalMs, remaining));
    } else if (state.value === 'talking') {
      schedulePoll(attempt, talkingHeartbeatIntervalMs);
    }
  }

  async function acquireMicrophone(attempt: TalkAttempt): Promise<MediaStream | undefined> {
    let permissionStream: MediaStream;
    try {
      permissionStream = await mediaDevices.getUserMedia({ audio: true });
    } catch (mediaError) {
      if (mediaError instanceof SafeTalkError || isPermissionDenied(mediaError)) {
        throw new SafeTalkError(
          isPermissionDenied(mediaError) ? 'microphone-denied' : 'microphone-unavailable',
        );
      }
      throw new SafeTalkError('microphone-unavailable');
    }
    if (!isCurrent(attempt)) {
      stopTracks(permissionStream);
      return undefined;
    }

    let devices: MediaDeviceInfo[];
    try {
      devices = await mediaDevices.enumerateDevices();
    } catch (_error) {
      stopTracks(permissionStream);
      throw new SafeTalkError('microphone-unavailable');
    }
    if (!isCurrent(attempt)) {
      stopTracks(permissionStream);
      return undefined;
    }
    const inputs = devices
      .filter((device) => device.kind === 'audioinput' && isNonBlankString(device.deviceId))
      .map((device) => ({
        deviceId: device.deviceId,
        groupId: device.groupId || '',
        label: device.label || '',
      }));
    audioInputs.value = inputs;
    const selected = inputs.some((input) => input.deviceId === selectedAudioInputId.value)
      ? selectedAudioInputId.value
      : inputs[0]?.deviceId || '';
    selectedAudioInputId.value = selected;
    if (!selected) return permissionStream;

    let selectedStream: MediaStream;
    try {
      selectedStream = await mediaDevices.getUserMedia({
        audio: { deviceId: { exact: selected } },
      });
    } catch (_error) {
      stopTracks(permissionStream);
      throw new SafeTalkError('microphone-unavailable');
    }
    if (!isCurrent(attempt)) {
      stopTracks(permissionStream);
      stopTracks(selectedStream);
      return undefined;
    }
    stopTracks(permissionStream);
    return selectedStream;
  }

  async function runStart(
    source: BroadcastStartParams,
    operation: TalkStartOperation,
  ): Promise<void> {
    if (activeCleanupPromise) await activeCleanupPromise;
    if (operation.releaseRequested) return;
    await finishStaleCleanup();
    if (disposed || operation.releaseRequested) return;
    const attempt: TalkAttempt = {
      generation: ++generation,
      startOperation: operation,
      releaseRequested: false,
      pushDestroyed: false,
      requestDeadline: 0,
    };
    currentAttempt = attempt;
    state.value = 'requesting';
    elapsed.value = 0;
    error.value = null;

    try {
      if (
        !isNonBlankString(source.deviceIdentification) ||
        !isNonBlankString(source.channelIdentification)
      ) {
        throw new SafeTalkError('request-failed');
      }
      const stream = await acquireMicrophone(attempt);
      if (!stream || !isCurrent(attempt)) return;
      attempt.stream = stream;

      let startResult: BroadcastStartResult | undefined = await api.start(source);
      const session = isNonBlankString(startResult?.sessionId)
        ? { ...source, sessionId: startResult.sessionId }
        : undefined;
      const validStartResult = !!startResult && isValidStartResult(startResult);
      const waitInviteTimeoutSeconds = startResult?.waitInviteTimeoutSeconds || 0;
      let privatePublishUrl = startResult?.publishUrl || '';
      startResult = undefined;
      if (!validStartResult || !session) {
        privatePublishUrl = '';
        if (session) await stopExact(session);
        throw new SafeTalkError('request-failed');
      }
      if (!isCurrent(attempt)) {
        await stopExact(session);
        stopTracks(stream);
        return;
      }
      attempt.session = session;
      const publishWaitMs = clamp(waitInviteTimeoutSeconds * 1000, 100, MAX_PUBLISH_WAIT_MS);
      attempt.requestDeadline = now() + publishWaitMs + statusRequestTimeoutMs;
      attempt.push = createPushAdapter();
      let publishResult: DeadlineResult<TalkPushResult>;
      try {
        publishResult = await publishWithDeadline(
          attempt,
          privatePublishUrl,
          stream,
          publishWaitMs,
        );
      } finally {
        privatePublishUrl = '';
      }
      if (!isCurrent(attempt)) return;
      if (publishResult.timedOut) {
        await finishPublishTimeout(attempt);
        return;
      }
      if (publishResult.error) throw publishResult.error;
      if (publishResult.value === 'stale') return;

      await pollStatus(attempt);
    } catch (caught) {
      if (!isCurrent(attempt)) {
        stopTracks(attempt.stream);
        return;
      }
      if (caught instanceof BroadcastApiError) {
        if (caught.code) await applyCodeFailure(attempt, caught.code);
        else await releaseAttempt(attempt, 'failed', { reason: 'request-failed' });
      } else {
        const nextError: TalkUserError = {
          reason: caught instanceof SafeTalkError ? caught.reason : 'publish-failed',
        };
        await releaseAttempt(attempt, 'failed', nextError);
      }
    }
  }

  function start(source: BroadcastStartParams): Promise<void> {
    if (startOperation && !startOperation.releaseRequested && startOperation.promise) {
      return startOperation.promise;
    }
    if (currentAttempt && !currentAttempt.releaseRequested) return Promise.resolve();
    const operation: TalkStartOperation = {
      releaseRequested: false,
    };
    const starting = runStart({ ...source }, operation);
    operation.promise = starting;
    startOperation = operation;
    void starting.finally(() => {
      if (startOperation === operation) startOperation = undefined;
    });
    return starting;
  }

  function stop(): Promise<void> {
    if (startOperation) startOperation.releaseRequested = true;
    const attempt = currentAttempt;
    if (!attempt) {
      state.value = 'idle';
      elapsed.value = 0;
      error.value = null;
      return activeCleanupPromise || finishStaleCleanup();
    }
    if (attempt.cleanupPromise) return attempt.cleanupPromise;
    state.value = 'idle';
    elapsed.value = 0;
    error.value = null;
    return cleanupAttempt(attempt);
  }

  function channelChanged(): Promise<void> {
    return stop();
  }

  function playbackInterrupted(): Promise<void> {
    return stop();
  }

  async function dispose(): Promise<void> {
    if (!disposed) {
      disposed = true;
      for (const remove of removeLifecycleListeners.splice(0)) remove();
    }
    await stop();
  }

  const releaseOnBlur = () => {
    void stop();
  };
  const releaseWhenHidden = () => {
    if (!lifecycle.isVisible()) void stop();
    else void finishStaleCleanup();
  };
  const finishAfterPageShow = () => {
    void finishStaleCleanup();
  };
  const releaseBeforeUnload = () => {
    if (currentAttempt?.session) {
      try {
        bestEffortUnloadStop(currentAttempt.session);
      } catch (_error) {
        // A best-effort unload transport must never prevent local cleanup from starting.
      }
    }
    void stop();
  };
  removeLifecycleListeners.push(
    lifecycle.addEventListener('blur', releaseOnBlur),
    lifecycle.addEventListener('visibilitychange', releaseWhenHidden),
    lifecycle.addEventListener('pageshow', finishAfterPageShow),
    lifecycle.addEventListener('beforeunload', releaseBeforeUnload),
  );

  if (getCurrentInstance()) {
    onBeforeUnmount(() => {
      void dispose();
    });
  }

  return {
    state,
    elapsed,
    error,
    disabledReason,
    audioInputs,
    selectedAudioInputId,
    setDisabledReason,
    selectAudioInput,
    start,
    stop,
    channelChanged,
    playbackInterrupted,
    dispose,
  };
}
