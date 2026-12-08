export type WebRtcExchangeErrorCode =
  | 'PCMA_UNAVAILABLE'
  | 'INVALID_PCMA_OFFER'
  | 'OFFER_FAILED'
  | 'HTTP_ERROR'
  | 'INVALID_ANSWER'
  | 'NETWORK_ERROR'
  | 'ANSWER_APPLY_FAILED';

export class WebRtcExchangeError extends Error {
  readonly code: WebRtcExchangeErrorCode;
  readonly status?: number;

  constructor(code: WebRtcExchangeErrorCode, status?: number) {
    super(
      status === undefined
        ? `WebRTC exchange failed: ${code}`
        : `WebRTC exchange failed: ${code} (${status})`,
    );
    this.name = 'WebRtcExchangeError';
    this.code = code;
    this.status = status;
  }
}

export interface WebRtcAnswer {
  type: 'answer';
  sdp: string;
}

export function parseWebRtcAnswer(payload: unknown): WebRtcAnswer {
  if (!payload || typeof payload !== 'object') {
    throw new WebRtcExchangeError('INVALID_ANSWER');
  }
  const candidate = payload as Record<string, unknown>;
  if (
    candidate.code !== 0 ||
    candidate.type !== 'answer' ||
    typeof candidate.sdp !== 'string' ||
    !candidate.sdp.trim()
  ) {
    throw new WebRtcExchangeError('INVALID_ANSWER');
  }
  return { type: 'answer', sdp: candidate.sdp };
}

export interface WebRtcPlayHooks {
  onMediaReady?: () => void;
  onMediaUnavailable?: () => void;
  onConnectionError?: () => void;
}

export interface WebRtcPlayExchangeDependencies {
  createPeerConnection?: () => RTCPeerConnection;
  fetchImpl?: typeof fetch;
  getAudioCapabilities?: () => RTCRtpCapabilities | null;
  iceGatheringTimeoutMs?: number;
}

interface ActiveExchange {
  generation: number;
  controller: AbortController;
  peer: RTCPeerConnection;
  mediaElement: HTMLVideoElement;
  hooks: WebRtcPlayHooks;
  iceTimer?: ReturnType<typeof setTimeout>;
  remoteTrackAttached: boolean;
  iceConnected: boolean;
  mediaReadyEmitted: boolean;
  fallbackStream?: MediaStream;
}

export type WebRtcPlayResult = 'active' | 'stale';

function defaultCreatePeerConnection(): RTCPeerConnection {
  return new RTCPeerConnection();
}

function defaultFetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  return fetch(input, init);
}

function defaultGetAudioCapabilities(): RTCRtpCapabilities | null {
  return typeof RTCRtpReceiver !== 'undefined' && RTCRtpReceiver.getCapabilities
    ? RTCRtpReceiver.getCapabilities('audio')
    : null;
}

export function isPcmaOnlySdp(sdp: string): boolean {
  const lines = sdp.split(/\r?\n/);
  const audioLines = lines.filter((line) => line.startsWith('m=audio '));
  if (!audioLines.length) return false;

  const rtpMap = new Map<string, string>();
  for (const line of lines) {
    const match = /^a=rtpmap:(\d+)\s+([^\s]+)/i.exec(line.trim());
    if (match) rtpMap.set(match[1], match[2]);
  }

  return audioLines.every((audioLine) => {
    const audioParts = audioLine.trim().split(/\s+/);
    if (audioParts.length < 4 || audioParts[1] === '0') return false;
    const payloads = audioParts.slice(3);
    if (!payloads.length) return false;
    return payloads.every((payload) => {
      const codec = rtpMap.get(payload);
      if (!codec) return payload === '8';
      return /^PCMA\/8000(?:\/1)?$/i.test(codec);
    });
  });
}

export function selectPcmaCodecs(capabilities: RTCRtpCapabilities | null): RTCRtpCodecCapability[] {
  if (!capabilities) return [];
  return capabilities.codecs.filter(
    (codec) =>
      codec.mimeType.toLowerCase() === 'audio/pcma' &&
      codec.clockRate === 8000 &&
      (codec.channels === undefined || codec.channels === 1),
  );
}

/**
 * Owns one WebRTC play exchange at a time. A new play or destroy operation aborts and fences the
 * previous generation so late SDP answers cannot attach to the current media element.
 */
export class WebRtcPlayExchange {
  private readonly createPeerConnection: () => RTCPeerConnection;
  private readonly fetchImpl: typeof fetch;
  private readonly getAudioCapabilities: () => RTCRtpCapabilities | null;
  private readonly iceGatheringTimeoutMs: number;
  private generation = 0;
  private active?: ActiveExchange;

  constructor(dependencies: WebRtcPlayExchangeDependencies = {}) {
    this.createPeerConnection = dependencies.createPeerConnection || defaultCreatePeerConnection;
    this.fetchImpl = dependencies.fetchImpl || defaultFetch;
    this.getAudioCapabilities = dependencies.getAudioCapabilities || defaultGetAudioCapabilities;
    this.iceGatheringTimeoutMs = dependencies.iceGatheringTimeoutMs ?? 3000;
  }

  async play(
    url: string,
    mediaElement: HTMLVideoElement,
    hooks: WebRtcPlayHooks = {},
  ): Promise<WebRtcPlayResult> {
    this.retireActive();
    const active: ActiveExchange = {
      generation: ++this.generation,
      controller: new AbortController(),
      peer: this.createPeerConnection(),
      mediaElement,
      hooks,
      remoteTrackAttached: false,
      iceConnected: false,
      mediaReadyEmitted: false,
    };
    this.active = active;
    this.bindPeerEvents(active);

    try {
      const videoTransceiver = active.peer.addTransceiver('video', { direction: 'recvonly' });
      const audioTransceiver = active.peer.addTransceiver('audio', { direction: 'recvonly' });
      void videoTransceiver;

      const pcma = selectPcmaCodecs(this.getAudioCapabilities());
      if (!pcma.length || typeof audioTransceiver.setCodecPreferences !== 'function') {
        throw new WebRtcExchangeError('PCMA_UNAVAILABLE');
      }
      try {
        audioTransceiver.setCodecPreferences(pcma);
      } catch (_error) {
        throw new WebRtcExchangeError('PCMA_UNAVAILABLE');
      }

      let offer: RTCSessionDescriptionInit;
      try {
        offer = await active.peer.createOffer();
        if (!this.isCurrent(active)) return 'stale';
        if (!offer.sdp || !isPcmaOnlySdp(offer.sdp)) {
          throw new WebRtcExchangeError('INVALID_PCMA_OFFER');
        }
        await active.peer.setLocalDescription(offer);
      } catch (error) {
        if (error instanceof WebRtcExchangeError) throw error;
        throw new WebRtcExchangeError('OFFER_FAILED');
      }
      if (!this.isCurrent(active)) return 'stale';

      await this.waitForIceGathering(active);
      if (!this.isCurrent(active)) return 'stale';
      const localSdp = active.peer.localDescription?.sdp;
      if (!localSdp || !isPcmaOnlySdp(localSdp)) {
        throw new WebRtcExchangeError('INVALID_PCMA_OFFER');
      }

      let response: Response;
      try {
        response = await this.fetchImpl(url, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: localSdp,
          signal: active.controller.signal,
          credentials: 'omit',
          referrerPolicy: 'no-referrer',
        });
      } catch (_error) {
        if (!this.isCurrent(active)) return 'stale';
        throw new WebRtcExchangeError('NETWORK_ERROR');
      }
      if (!this.isCurrent(active)) return 'stale';
      if (!response.ok) throw new WebRtcExchangeError('HTTP_ERROR', response.status);

      let payload: unknown;
      try {
        payload = await response.json();
      } catch (_error) {
        throw new WebRtcExchangeError('INVALID_ANSWER');
      }
      if (!this.isCurrent(active)) return 'stale';
      const answer = parseWebRtcAnswer(payload);
      try {
        await active.peer.setRemoteDescription(answer);
      } catch (_error) {
        throw new WebRtcExchangeError('ANSWER_APPLY_FAILED');
      }
      return this.isCurrent(active) ? 'active' : 'stale';
    } catch (error) {
      if (!this.isCurrent(active)) return 'stale';
      this.retire(active);
      if (error instanceof WebRtcExchangeError) throw error;
      throw new WebRtcExchangeError('NETWORK_ERROR');
    }
  }

  destroy(): void {
    this.generation += 1;
    this.retireActive();
  }

  markMediaUnavailable(): void {
    const active = this.active;
    if (!active || !this.isCurrent(active)) return;
    active.mediaReadyEmitted = false;
    active.hooks.onMediaUnavailable?.();
  }

  refreshMediaReadiness(): void {
    const active = this.active;
    if (active) this.emitMediaReadiness(active);
  }

  private isCurrent(active: ActiveExchange): boolean {
    return this.active === active && this.generation === active.generation;
  }

  private bindPeerEvents(active: ActiveExchange): void {
    active.peer.ontrack = (event) => {
      if (!this.isCurrent(active)) return;
      let stream = event.streams?.[0];
      if (!stream) {
        if (!active.fallbackStream) {
          active.fallbackStream = new MediaStream([event.track]);
        } else {
          active.fallbackStream.addTrack(event.track);
        }
        stream = active.fallbackStream;
      }
      active.mediaElement.srcObject = stream;
      active.remoteTrackAttached = true;
      this.emitMediaReadiness(active);
    };
    active.peer.oniceconnectionstatechange = () => {
      if (!this.isCurrent(active)) return;
      const state = active.peer.iceConnectionState;
      active.iceConnected = state === 'connected' || state === 'completed';
      if (active.iceConnected) {
        this.emitMediaReadiness(active);
      } else if (state === 'failed' || state === 'disconnected' || state === 'closed') {
        active.mediaReadyEmitted = false;
        active.hooks.onMediaUnavailable?.();
        active.hooks.onConnectionError?.();
      }
    };
  }

  private emitMediaReadiness(active: ActiveExchange): void {
    if (
      this.isCurrent(active) &&
      active.remoteTrackAttached &&
      active.iceConnected &&
      !active.mediaReadyEmitted
    ) {
      active.mediaReadyEmitted = true;
      active.hooks.onMediaReady?.();
    }
  }

  private waitForIceGathering(active: ActiveExchange): Promise<void> {
    if (active.peer.iceGatheringState === 'complete') return Promise.resolve();
    return new Promise((resolve) => {
      let settled = false;
      const finish = () => {
        if (settled) return;
        settled = true;
        if (active.iceTimer) clearTimeout(active.iceTimer);
        active.iceTimer = undefined;
        active.peer.onicegatheringstatechange = null;
        resolve();
      };
      active.peer.onicegatheringstatechange = () => {
        if (active.peer.iceGatheringState === 'complete') finish();
      };
      active.controller.signal.addEventListener('abort', finish, { once: true });
      active.iceTimer = setTimeout(finish, this.iceGatheringTimeoutMs);
    });
  }

  private retireActive(): void {
    if (this.active) this.retire(this.active);
  }

  private retire(active: ActiveExchange): void {
    if (this.active === active) this.active = undefined;
    active.controller.abort();
    if (active.iceTimer) clearTimeout(active.iceTimer);
    active.iceTimer = undefined;
    active.peer.ontrack = null;
    active.peer.oniceconnectionstatechange = null;
    active.peer.onicegatheringstatechange = null;
    active.peer.close();
    active.mediaElement.srcObject = null;
    active.hooks.onMediaUnavailable?.();
  }
}
