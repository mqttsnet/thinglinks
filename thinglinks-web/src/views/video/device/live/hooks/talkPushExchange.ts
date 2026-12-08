import {
  isPcmaOnlySdp,
  parseWebRtcAnswer,
  selectPcmaCodecs,
} from '/@/components/video/player/webrtcExchange';

export type TalkPushExchangeErrorCode =
  | 'MISSING_AUDIO_TRACK'
  | 'PCMA_UNAVAILABLE'
  | 'INVALID_PCMA_OFFER'
  | 'OFFER_FAILED'
  | 'HTTP_ERROR'
  | 'INVALID_ANSWER'
  | 'NETWORK_ERROR'
  | 'ANSWER_APPLY_FAILED';

export class TalkPushExchangeError extends Error {
  readonly code: TalkPushExchangeErrorCode;
  readonly status?: number;

  constructor(code: TalkPushExchangeErrorCode, status?: number) {
    super(
      status === undefined
        ? `Talk push exchange failed: ${code}`
        : `Talk push exchange failed: ${code} (${status})`,
    );
    this.name = 'TalkPushExchangeError';
    this.code = code;
    this.status = status;
  }
}

export interface TalkPushExchangeHooks {
  onConnectionLost?: () => void;
}

export interface TalkPushExchangeDependencies {
  createPeerConnection?: () => RTCPeerConnection;
  fetchImpl?: typeof fetch;
  getAudioCapabilities?: () => RTCRtpCapabilities | null;
  iceGatheringTimeoutMs?: number;
}

interface ActiveTalkPushExchange {
  generation: number;
  controller: AbortController;
  peer: RTCPeerConnection;
  stream: MediaStream;
  hooks: TalkPushExchangeHooks;
  iceTimer?: ReturnType<typeof setTimeout>;
}

export type TalkPushResult = 'active' | 'stale';

function defaultCreatePeerConnection(): RTCPeerConnection {
  return new RTCPeerConnection();
}

function defaultFetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  return fetch(input, init);
}

function defaultGetAudioCapabilities(): RTCRtpCapabilities | null {
  return typeof RTCRtpSender !== 'undefined' && RTCRtpSender.getCapabilities
    ? RTCRtpSender.getCapabilities('audio')
    : null;
}

/**
 * Owns one audio-only WebRTC publish exchange. The bearer URL deliberately lives in an ECMAScript
 * private field, never in Vue state or an enumerable object property, and is erased as soon as the
 * SDP exchange settles.
 */
export class TalkPushExchange {
  readonly #createPeerConnection: () => RTCPeerConnection;
  readonly #fetchImpl: typeof fetch;
  readonly #getAudioCapabilities: () => RTCRtpCapabilities | null;
  readonly #iceGatheringTimeoutMs: number;
  #generation = 0;
  #active?: ActiveTalkPushExchange;
  #publishUrl?: string;
  #publishUrlGeneration = 0;

  constructor(dependencies: TalkPushExchangeDependencies = {}) {
    this.#createPeerConnection = dependencies.createPeerConnection || defaultCreatePeerConnection;
    this.#fetchImpl = dependencies.fetchImpl || defaultFetch;
    this.#getAudioCapabilities = dependencies.getAudioCapabilities || defaultGetAudioCapabilities;
    this.#iceGatheringTimeoutMs = dependencies.iceGatheringTimeoutMs ?? 3000;
  }

  async publish(
    publishUrl: string,
    stream: MediaStream,
    hooks: TalkPushExchangeHooks = {},
  ): Promise<TalkPushResult> {
    this.#retireActive();
    const active: ActiveTalkPushExchange = {
      generation: ++this.#generation,
      controller: new AbortController(),
      peer: this.#createPeerConnection(),
      stream,
      hooks,
    };
    this.#active = active;
    this.#publishUrl = publishUrl;
    this.#publishUrlGeneration = active.generation;
    this.#bindPeerEvents(active);

    try {
      const audioTrack = stream.getAudioTracks()[0];
      if (!audioTrack) throw new TalkPushExchangeError('MISSING_AUDIO_TRACK');

      const transceiver = active.peer.addTransceiver(audioTrack, {
        direction: 'sendonly',
        streams: [stream],
      });
      const pcma = selectPcmaCodecs(this.#getAudioCapabilities());
      if (!pcma.length || typeof transceiver.setCodecPreferences !== 'function') {
        throw new TalkPushExchangeError('PCMA_UNAVAILABLE');
      }
      try {
        transceiver.setCodecPreferences(pcma);
      } catch (_error) {
        throw new TalkPushExchangeError('PCMA_UNAVAILABLE');
      }

      let offer: RTCSessionDescriptionInit;
      try {
        offer = await active.peer.createOffer();
        if (!this.#isCurrent(active)) return 'stale';
        if (!offer.sdp || !isPcmaOnlySdp(offer.sdp)) {
          throw new TalkPushExchangeError('INVALID_PCMA_OFFER');
        }
        await active.peer.setLocalDescription(offer);
      } catch (error) {
        if (error instanceof TalkPushExchangeError) throw error;
        throw new TalkPushExchangeError('OFFER_FAILED');
      }
      if (!this.#isCurrent(active)) return 'stale';

      await this.#waitForIceGathering(active);
      if (!this.#isCurrent(active)) return 'stale';
      const localSdp = active.peer.localDescription?.sdp;
      if (!localSdp || !isPcmaOnlySdp(localSdp)) {
        throw new TalkPushExchangeError('INVALID_PCMA_OFFER');
      }

      let response: Response;
      try {
        response = await this.#fetchImpl(this.#publishUrl as string, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: localSdp,
          signal: active.controller.signal,
          credentials: 'omit',
          referrerPolicy: 'no-referrer',
        });
      } catch (_error) {
        if (!this.#isCurrent(active)) return 'stale';
        throw new TalkPushExchangeError('NETWORK_ERROR');
      }
      if (!this.#isCurrent(active)) return 'stale';
      if (!response.ok) throw new TalkPushExchangeError('HTTP_ERROR', response.status);

      let payload: unknown;
      try {
        payload = await response.json();
      } catch (_error) {
        throw new TalkPushExchangeError('INVALID_ANSWER');
      }
      if (!this.#isCurrent(active)) return 'stale';

      let answer: RTCSessionDescriptionInit;
      try {
        answer = parseWebRtcAnswer(payload);
      } catch (_error) {
        throw new TalkPushExchangeError('INVALID_ANSWER');
      }
      try {
        await active.peer.setRemoteDescription(answer);
      } catch (_error) {
        throw new TalkPushExchangeError('ANSWER_APPLY_FAILED');
      }
      return this.#isCurrent(active) ? 'active' : 'stale';
    } catch (error) {
      if (!this.#isCurrent(active)) return 'stale';
      this.#retire(active);
      if (error instanceof TalkPushExchangeError) throw error;
      throw new TalkPushExchangeError('NETWORK_ERROR');
    } finally {
      publishUrl = '';
      if (this.#publishUrlGeneration === active.generation) {
        this.#publishUrl = undefined;
        this.#publishUrlGeneration = 0;
      }
    }
  }

  destroy(): void {
    this.#generation += 1;
    this.#publishUrl = undefined;
    this.#publishUrlGeneration = 0;
    this.#retireActive();
  }

  #isCurrent(active: ActiveTalkPushExchange): boolean {
    return this.#active === active && this.#generation === active.generation;
  }

  #bindPeerEvents(active: ActiveTalkPushExchange): void {
    active.peer.oniceconnectionstatechange = () => {
      if (!this.#isCurrent(active)) return;
      const connectionState = active.peer.iceConnectionState;
      if (
        connectionState === 'failed' ||
        connectionState === 'disconnected' ||
        connectionState === 'closed'
      ) {
        active.hooks.onConnectionLost?.();
      }
    };
  }

  #waitForIceGathering(active: ActiveTalkPushExchange): Promise<void> {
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
      active.iceTimer = setTimeout(finish, this.#iceGatheringTimeoutMs);
    });
  }

  #retireActive(): void {
    if (this.#active) this.#retire(this.#active);
  }

  #retire(active: ActiveTalkPushExchange): void {
    if (this.#active === active) this.#active = undefined;
    try {
      active.controller.abort();
    } catch (_error) {
      // Continue local media teardown.
    }
    if (active.iceTimer) clearTimeout(active.iceTimer);
    active.iceTimer = undefined;
    active.peer.onicegatheringstatechange = null;
    active.peer.oniceconnectionstatechange = null;
    try {
      active.peer.close();
    } catch (_error) {
      // Continue stopping owned tracks even if a browser peer implementation throws.
    }
    const stopped = new Set<MediaStreamTrack>();
    for (const track of active.stream.getTracks()) {
      if (stopped.has(track)) continue;
      stopped.add(track);
      try {
        track.stop();
      } catch (_error) {
        // Continue stopping the remaining owned tracks.
      }
    }
  }
}
