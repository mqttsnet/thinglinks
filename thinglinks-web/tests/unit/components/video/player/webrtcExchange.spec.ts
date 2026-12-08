import {
  WebRtcExchangeError,
  WebRtcPlayExchange,
  isPcmaOnlySdp,
  parseWebRtcAnswer,
  selectPcmaCodecs,
} from '/@/components/video/player/webrtcExchange';

const PCMA_OFFER = [
  'v=0',
  'm=audio 9 UDP/TLS/RTP/SAVPF 8',
  'a=rtpmap:8 PCMA/8000',
  'm=video 9 UDP/TLS/RTP/SAVPF 96',
  'a=rtpmap:96 H264/90000',
  '',
].join('\r\n');

const PCMA_CAPABILITY = {
  mimeType: 'audio/PCMA',
  clockRate: 8000,
  channels: 1,
};

class Deferred<T> {
  readonly promise: Promise<T>;
  private resolvePromise!: (value: T) => void;

  constructor() {
    this.promise = new Promise<T>((resolve) => {
      this.resolvePromise = resolve;
    });
  }

  resolve(value: T) {
    this.resolvePromise(value);
  }
}

class FakeTransceiver {
  readonly setCodecPreferences = jest.fn();
}

class FakePeerConnection {
  readonly transceivers: Array<{ kind: string; direction: string; value: FakeTransceiver }> = [];
  readonly remoteDescriptions: RTCSessionDescriptionInit[] = [];
  readonly close = jest.fn();
  readonly createOffer = jest.fn(async () => ({ type: 'offer' as const, sdp: PCMA_OFFER }));
  readonly setLocalDescription = jest.fn(async (description: RTCSessionDescriptionInit) => {
    this.localDescription = description;
  });
  readonly setRemoteDescription = jest.fn(async (description: RTCSessionDescriptionInit) => {
    this.remoteDescriptions.push(description);
  });
  localDescription: RTCSessionDescriptionInit | null = null;
  iceGatheringState: RTCIceGatheringState = 'complete';
  iceConnectionState: RTCIceConnectionState = 'new';
  onicegatheringstatechange: (() => void) | null = null;
  oniceconnectionstatechange: (() => void) | null = null;
  ontrack: ((event: RTCTrackEvent) => void) | null = null;

  addTransceiver(kind: string, init: RTCRtpTransceiverInit) {
    const value = new FakeTransceiver();
    this.transceivers.push({ kind, direction: init.direction || '', value });
    return value;
  }
}

function jsonResponse(body: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  } as Response;
}

async function waitUntil(predicate: () => boolean): Promise<void> {
  for (let attempt = 0; attempt < 20; attempt += 1) {
    if (predicate()) return;
    await Promise.resolve();
  }
  throw new Error('condition was not reached');
}

function createAdapter(options?: {
  peers?: FakePeerConnection[];
  fetchImpl?: jest.Mock;
  capabilities?: RTCRtpCapabilities | null;
}) {
  const peers = options?.peers || [new FakePeerConnection()];
  let peerIndex = 0;
  const fetchImpl =
    options?.fetchImpl ||
    jest.fn(async () => jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=answer\r\n' }));
  const adapter = new WebRtcPlayExchange({
    createPeerConnection: () => peers[peerIndex++] as unknown as RTCPeerConnection,
    fetchImpl,
    getAudioCapabilities: () =>
      options && 'capabilities' in options
        ? options.capabilities || null
        : ({ codecs: [PCMA_CAPABILITY] } as RTCRtpCapabilities),
  });
  return { adapter, fetchImpl, peers };
}

describe('parseWebRtcAnswer', () => {
  it('accepts only the frozen D8 JSON answer shape', () => {
    expect(parseWebRtcAnswer({ code: 0, type: 'answer', sdp: 'v=0\r\n' })).toEqual({
      type: 'answer',
      sdp: 'v=0\r\n',
    });
  });

  it.each([
    null,
    {},
    { code: '0', type: 'answer', sdp: 'v=0' },
    { code: -1, type: 'answer', sdp: 'v=0' },
    { code: 0, type: 'offer', sdp: 'v=0' },
    { code: 0, type: 'answer', sdp: '' },
    { code: 0, type: 'answer', sdp: '   ' },
  ])('rejects malformed answer %#', (payload) => {
    expect(() => parseWebRtcAnswer(payload)).toThrow(
      expect.objectContaining({ code: 'INVALID_ANSWER' }),
    );
  });
});

describe('PCMA negotiation helpers', () => {
  it('selects only mono audio/PCMA at 8000 Hz', () => {
    expect(
      selectPcmaCodecs({
        codecs: [
          PCMA_CAPABILITY,
          { mimeType: 'audio/PCMA', clockRate: 16000, channels: 1 },
          { mimeType: 'audio/PCMA', clockRate: 8000, channels: 2 },
          { mimeType: 'audio/opus', clockRate: 48000, channels: 2 },
        ],
      } as RTCRtpCapabilities),
    ).toEqual([PCMA_CAPABILITY]);
  });

  it.each([
    ['static payload 8', 'm=audio 9 UDP/TLS/RTP/SAVPF 8\r\n', true],
    [
      'explicit PCMA mapping',
      'm=audio 9 UDP/TLS/RTP/SAVPF 126\r\na=rtpmap:126 PCMA/8000/1\r\n',
      true,
    ],
    [
      'mixed PCMA and Opus',
      'm=audio 9 UDP/TLS/RTP/SAVPF 8 111\r\na=rtpmap:111 opus/48000/2\r\n',
      false,
    ],
    [
      'a later audio section containing Opus',
      [
        'm=audio 9 UDP/TLS/RTP/SAVPF 8',
        'a=rtpmap:8 PCMA/8000',
        'm=audio 9 UDP/TLS/RTP/SAVPF 111',
        'a=rtpmap:111 opus/48000/2',
        '',
      ].join('\r\n'),
      false,
    ],
    ['no audio media', 'm=video 9 UDP/TLS/RTP/SAVPF 96\r\n', false],
  ])('validates a PCMA-only SDP: %s', (_label, sdp, expected) => {
    expect(isPcmaOnlySdp(sdp)).toBe(expected);
  });
});

describe('WebRtcPlayExchange', () => {
  it('posts the exact raw PCMA offer as application/json and applies the strict answer', async () => {
    const peer = new FakePeerConnection();
    const { adapter, fetchImpl } = createAdapter({ peers: [peer] });
    const video = document.createElement('video');
    const exactUrl =
      'https://media.example.test/index/api/webrtc?app=rtp&stream=a%2Fb&token=A%2BB%3D';

    const result = await adapter.play(exactUrl, video);

    expect(result).toBe('active');
    expect(peer.transceivers.map(({ kind, direction }) => ({ kind, direction }))).toEqual([
      { kind: 'video', direction: 'recvonly' },
      { kind: 'audio', direction: 'recvonly' },
    ]);
    expect(peer.transceivers[1].value.setCodecPreferences).toHaveBeenCalledWith([PCMA_CAPABILITY]);
    expect(fetchImpl).toHaveBeenCalledWith(
      exactUrl,
      expect.objectContaining({
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: PCMA_OFFER,
        signal: expect.any(AbortSignal),
        credentials: 'omit',
        referrerPolicy: 'no-referrer',
      }),
    );
    expect(peer.remoteDescriptions).toEqual([{ type: 'answer', sdp: 'v=0\r\na=answer\r\n' }]);
  });

  it('fails closed before fetch when PCMA at 8000 Hz is unavailable', async () => {
    const peer = new FakePeerConnection();
    const { adapter, fetchImpl } = createAdapter({
      peers: [peer],
      capabilities: {
        codecs: [{ mimeType: 'audio/opus', clockRate: 48000, channels: 2 }],
      } as RTCRtpCapabilities,
    });

    await expect(
      adapter.play('https://media.example.test/webrtc', document.createElement('video')),
    ).rejects.toMatchObject({ code: 'PCMA_UNAVAILABLE' });
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(peer.close).toHaveBeenCalledTimes(1);
  });

  it('fails closed when the browser offer retains a non-PCMA audio codec', async () => {
    const peer = new FakePeerConnection();
    peer.createOffer.mockResolvedValue({
      type: 'offer',
      sdp: [
        'v=0',
        'm=audio 9 UDP/TLS/RTP/SAVPF 8 111',
        'a=rtpmap:8 PCMA/8000',
        'a=rtpmap:111 opus/48000/2',
        '',
      ].join('\r\n'),
    });
    const { adapter, fetchImpl } = createAdapter({ peers: [peer] });

    await expect(
      adapter.play('https://media.example.test/webrtc', document.createElement('video')),
    ).rejects.toMatchObject({ code: 'INVALID_PCMA_OFFER' });
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it.each([
    [503, { code: 0, type: 'answer', sdp: 'v=0' }, 'HTTP_ERROR'],
    [200, { code: -1, type: 'answer', sdp: 'v=0' }, 'INVALID_ANSWER'],
    [200, { code: 0, type: 'offer', sdp: 'v=0' }, 'INVALID_ANSWER'],
    [200, { code: 0, type: 'answer', sdp: '' }, 'INVALID_ANSWER'],
  ])('rejects response status/payload case %#', async (status, body, code) => {
    const fetchImpl = jest.fn(async () => jsonResponse(body, status));
    const { adapter } = createAdapter({ fetchImpl });
    await expect(
      adapter.play('https://media.example.test/webrtc', document.createElement('video')),
    ).rejects.toMatchObject({ code });
  });

  it('fences an older response after a newer URL starts', async () => {
    const firstResponse = new Deferred<Response>();
    const first = new FakePeerConnection();
    const second = new FakePeerConnection();
    const fetchImpl = jest
      .fn()
      .mockReturnValueOnce(firstResponse.promise)
      .mockResolvedValueOnce(jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=new\r\n' }));
    const { adapter } = createAdapter({ peers: [first, second], fetchImpl });
    const video = document.createElement('video');

    const oldPlay = adapter.play('https://media.example.test/old', video);
    await waitUntil(() => fetchImpl.mock.calls.length === 1);
    const newPlay = adapter.play('https://media.example.test/new', video);
    await expect(newPlay).resolves.toBe('active');
    firstResponse.resolve(jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=old\r\n' }));

    await expect(oldPlay).resolves.toBe('stale');
    expect(first.remoteDescriptions).toHaveLength(0);
    expect(first.close).toHaveBeenCalledTimes(1);
    expect(second.remoteDescriptions).toEqual([{ type: 'answer', sdp: 'v=0\r\na=new\r\n' }]);
  });

  it('destroy aborts the exchange, closes the peer, clears handlers, and detaches media', async () => {
    const response = new Deferred<Response>();
    const peer = new FakePeerConnection();
    const fetchImpl = jest.fn((_url: string, init: RequestInit) => {
      expect(init.signal?.aborted).toBe(false);
      return response.promise;
    });
    const { adapter } = createAdapter({ peers: [peer], fetchImpl });
    const video = document.createElement('video');
    const stream = {} as MediaStream;
    Object.defineProperty(video, 'srcObject', {
      configurable: true,
      writable: true,
      value: stream,
    });

    const pending = adapter.play('https://media.example.test/webrtc', video);
    await waitUntil(() => fetchImpl.mock.calls.length === 1);
    const signal = fetchImpl.mock.calls[0][1].signal as AbortSignal;
    adapter.destroy();

    expect(signal.aborted).toBe(true);
    expect(peer.close).toHaveBeenCalledTimes(1);
    expect(peer.ontrack).toBeNull();
    expect(peer.oniceconnectionstatechange).toBeNull();
    expect(video.srcObject).toBeNull();

    response.resolve(jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=late\r\n' }));
    await expect(pending).resolves.toBe('stale');
    expect(peer.remoteDescriptions).toHaveLength(0);
  });

  it.each(['track-first', 'connection-first'])(
    'emits media ready only after track and connected ICE: %s',
    async (order) => {
      const peer = new FakePeerConnection();
      const { adapter } = createAdapter({ peers: [peer] });
      const onMediaReady = jest.fn();
      await adapter.play('https://media.example.test/webrtc', document.createElement('video'), {
        onMediaReady,
      });

      const track = () => peer.ontrack?.({ streams: [{} as MediaStream] } as RTCTrackEvent);
      const connect = () => {
        peer.iceConnectionState = 'connected';
        peer.oniceconnectionstatechange?.();
      };
      if (order === 'track-first') {
        track();
        expect(onMediaReady).not.toHaveBeenCalled();
        connect();
      } else {
        connect();
        expect(onMediaReady).not.toHaveBeenCalled();
        track();
      }
      expect(onMediaReady).toHaveBeenCalledTimes(1);
    },
  );

  it('clears readiness on ICE disconnect and emits it again after reconnect', async () => {
    const peer = new FakePeerConnection();
    const { adapter } = createAdapter({ peers: [peer] });
    const onMediaReady = jest.fn();
    const onMediaUnavailable = jest.fn();
    await adapter.play('https://media.example.test/webrtc', document.createElement('video'), {
      onMediaReady,
      onMediaUnavailable,
    });

    peer.ontrack?.({ streams: [{} as MediaStream] } as RTCTrackEvent);
    peer.iceConnectionState = 'connected';
    peer.oniceconnectionstatechange?.();
    expect(onMediaReady).toHaveBeenCalledTimes(1);

    peer.iceConnectionState = 'disconnected';
    peer.oniceconnectionstatechange?.();
    expect(onMediaUnavailable).toHaveBeenCalledTimes(1);
    peer.iceConnectionState = 'connected';
    peer.oniceconnectionstatechange?.();
    expect(onMediaReady).toHaveBeenCalledTimes(2);
  });

  it('accumulates streamless audio and video tracks in one synthesized stream', async () => {
    const peer = new FakePeerConnection();
    const { adapter } = createAdapter({ peers: [peer] });
    const video = document.createElement('video');
    const onMediaReady = jest.fn();
    const originalMediaStream = globalThis.MediaStream;
    class FakeMediaStream {
      readonly tracks: MediaStreamTrack[];

      constructor(tracks: MediaStreamTrack[]) {
        this.tracks = tracks;
      }

      addTrack(track: MediaStreamTrack): void {
        this.tracks.push(track);
      }
    }
    Object.defineProperty(globalThis, 'MediaStream', {
      configurable: true,
      writable: true,
      value: FakeMediaStream,
    });

    try {
      await adapter.play('https://media.example.test/webrtc', video, { onMediaReady });
      const audioTrack = { kind: 'audio' } as MediaStreamTrack;
      const videoTrack = { kind: 'video' } as MediaStreamTrack;
      peer.ontrack?.({ streams: [], track: audioTrack } as unknown as RTCTrackEvent);
      const synthesizedStream = video.srcObject;
      peer.ontrack?.({ streams: [], track: videoTrack } as unknown as RTCTrackEvent);

      expect(video.srcObject).toBeInstanceOf(FakeMediaStream);
      expect(video.srcObject).toBe(synthesizedStream);
      expect((video.srcObject as unknown as FakeMediaStream).tracks).toEqual([
        audioTrack,
        videoTrack,
      ]);
      expect(onMediaReady).not.toHaveBeenCalled();

      peer.iceConnectionState = 'connected';
      peer.oniceconnectionstatechange?.();
      expect(onMediaReady).toHaveBeenCalledTimes(1);
    } finally {
      Object.defineProperty(globalThis, 'MediaStream', {
        configurable: true,
        writable: true,
        value: originalMediaStream,
      });
    }
  });

  it('never includes the endpoint URL in a thrown exchange error', async () => {
    const secretUrl = 'https://media.example.test/webrtc?token=do-not-leak';
    const { adapter } = createAdapter({
      fetchImpl: jest.fn(async () => {
        throw new Error(`request failed for ${secretUrl}`);
      }),
    });

    let thrown: unknown;
    try {
      await adapter.play(secretUrl, document.createElement('video'));
    } catch (error) {
      thrown = error;
    }
    expect(thrown).toBeInstanceOf(WebRtcExchangeError);
    expect(String(thrown)).not.toContain(secretUrl);
    expect(thrown).toMatchObject({ code: 'NETWORK_ERROR' });
  });
});
