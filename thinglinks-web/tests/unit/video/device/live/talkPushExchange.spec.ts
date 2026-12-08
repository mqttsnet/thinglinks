import {
  TalkPushExchange,
  TalkPushExchangeError,
} from '/@/views/video/device/live/hooks/talkPushExchange';

const PCMA_OFFER = ['v=0', 'm=audio 9 UDP/TLS/RTP/SAVPF 8', 'a=rtpmap:8 PCMA/8000', ''].join(
  '\r\n',
);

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

class FakeTrack {
  readonly kind = 'audio';
  readonly stop = jest.fn();
}

class FakeStream {
  constructor(readonly track: FakeTrack) {}

  getAudioTracks() {
    return [this.track] as unknown as MediaStreamTrack[];
  }

  getTracks() {
    return [this.track] as unknown as MediaStreamTrack[];
  }
}

class FakeTransceiver {
  readonly setCodecPreferences = jest.fn();
}

class FakePeerConnection {
  readonly added: Array<{
    track: MediaStreamTrack;
    direction: RTCRtpTransceiverDirection | undefined;
    streams: MediaStream[] | undefined;
  }> = [];
  readonly transceiver = new FakeTransceiver();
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

  addTransceiver(track: MediaStreamTrack, init?: RTCRtpTransceiverInit) {
    this.added.push({ track, direction: init?.direction, streams: init?.streams });
    return this.transceiver;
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

function createExchange(options?: {
  peers?: FakePeerConnection[];
  fetchImpl?: jest.Mock;
  capabilities?: RTCRtpCapabilities | null;
}) {
  const peers = options?.peers || [new FakePeerConnection()];
  let peerIndex = 0;
  const fetchImpl =
    options?.fetchImpl ||
    jest.fn(async () => jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=sendrecv\r\n' }));
  const exchange = new TalkPushExchange({
    createPeerConnection: () => peers[peerIndex++] as unknown as RTCPeerConnection,
    fetchImpl,
    getAudioCapabilities: () =>
      options && 'capabilities' in options
        ? options.capabilities || null
        : ({ codecs: [PCMA_CAPABILITY] } as RTCRtpCapabilities),
  });
  return { exchange, fetchImpl, peers };
}

describe('TalkPushExchange', () => {
  it('posts the exact private URL and raw PCMA SDP without credentials, referrer or platform headers', async () => {
    const peer = new FakePeerConnection();
    const track = new FakeTrack();
    const stream = new FakeStream(track) as unknown as MediaStream;
    const { exchange, fetchImpl } = createExchange({ peers: [peer] });
    const publishUrl =
      'https://media.example.test/index/api/webrtc?app=talk&stream=d_c&token=A%2BB%3D';

    await expect(exchange.publish(publishUrl, stream)).resolves.toBe('active');

    expect(peer.added).toEqual([{ track, direction: 'sendonly', streams: [stream] }]);
    expect(peer.transceiver.setCodecPreferences).toHaveBeenCalledWith([PCMA_CAPABILITY]);
    expect(fetchImpl).toHaveBeenCalledWith(publishUrl, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: PCMA_OFFER,
      signal: expect.any(AbortSignal),
      credentials: 'omit',
      referrerPolicy: 'no-referrer',
    });
    expect(peer.remoteDescriptions).toEqual([{ type: 'answer', sdp: 'v=0\r\na=sendrecv\r\n' }]);
    expect(JSON.stringify(exchange)).not.toContain('token');
    expect(JSON.stringify(exchange)).not.toContain('A%2BB%3D');
  });

  it.each([
    [null, 'PCMA_UNAVAILABLE'],
    [{ codecs: [{ mimeType: 'audio/opus', clockRate: 48000, channels: 2 }] }, 'PCMA_UNAVAILABLE'],
  ])(
    'fails closed before fetch for unsupported PCMA capabilities %#',
    async (capabilities, code) => {
      const track = new FakeTrack();
      const { exchange, fetchImpl } = createExchange({
        capabilities: capabilities as RTCRtpCapabilities | null,
      });

      await expect(
        exchange.publish(
          'https://media.example.test/webrtc?token=never-log-this',
          new FakeStream(track) as unknown as MediaStream,
        ),
      ).rejects.toMatchObject({ code });
      expect(fetchImpl).not.toHaveBeenCalled();
      expect(track.stop).toHaveBeenCalledTimes(1);
    },
  );

  it.each([
    [503, { code: 0, type: 'answer', sdp: 'v=0' }, 'HTTP_ERROR'],
    [200, { code: -1, type: 'answer', sdp: 'v=0' }, 'INVALID_ANSWER'],
    [200, { code: 0, type: 'offer', sdp: 'v=0' }, 'INVALID_ANSWER'],
    [200, { code: 0, type: 'answer', sdp: '' }, 'INVALID_ANSWER'],
  ])(
    'rejects strict response case %# without leaking the bearer URL',
    async (status, body, code) => {
      const publishUrl = 'https://media.example.test/webrtc?token=do-not-leak';
      const fetchImpl = jest.fn(async () => jsonResponse(body, status));
      const track = new FakeTrack();
      const { exchange } = createExchange({ fetchImpl });

      let caught: unknown;
      try {
        await exchange.publish(publishUrl, new FakeStream(track) as unknown as MediaStream);
      } catch (error) {
        caught = error;
      }

      expect(caught).toBeInstanceOf(TalkPushExchangeError);
      expect(caught).toMatchObject({ code });
      expect(String(caught)).not.toContain(publishUrl);
      expect(String(caught)).not.toContain('do-not-leak');
      expect(track.stop).toHaveBeenCalledTimes(1);
    },
  );

  it('aborts and fences a stale answer when a newer publish begins', async () => {
    const firstResponse = new Deferred<Response>();
    const firstPeer = new FakePeerConnection();
    const secondPeer = new FakePeerConnection();
    const firstTrack = new FakeTrack();
    const secondTrack = new FakeTrack();
    const fetchImpl = jest
      .fn()
      .mockImplementationOnce(() => firstResponse.promise)
      .mockResolvedValueOnce(jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=second\r\n' }));
    const { exchange } = createExchange({ peers: [firstPeer, secondPeer], fetchImpl });

    const first = exchange.publish(
      'https://media.example.test/webrtc?token=first',
      new FakeStream(firstTrack) as unknown as MediaStream,
    );
    await waitUntil(() => fetchImpl.mock.calls.length === 1);
    const second = exchange.publish(
      'https://media.example.test/webrtc?token=second',
      new FakeStream(secondTrack) as unknown as MediaStream,
    );
    await expect(second).resolves.toBe('active');

    firstResponse.resolve(jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=first\r\n' }));
    await expect(first).resolves.toBe('stale');
    expect(firstPeer.remoteDescriptions).toEqual([]);
    expect(firstPeer.close).toHaveBeenCalledTimes(1);
    expect(firstTrack.stop).toHaveBeenCalledTimes(1);
    expect(secondPeer.remoteDescriptions).toHaveLength(1);
    expect(secondTrack.stop).not.toHaveBeenCalled();
  });

  it('destroy aborts an in-flight request, closes the peer and stops the owned microphone', async () => {
    const response = new Deferred<Response>();
    const peer = new FakePeerConnection();
    const track = new FakeTrack();
    const fetchImpl = jest.fn((_url: string, init: RequestInit) => {
      expect(init.signal?.aborted).toBe(false);
      return response.promise;
    });
    const { exchange } = createExchange({ peers: [peer], fetchImpl });

    const publishing = exchange.publish(
      'https://media.example.test/webrtc?token=private',
      new FakeStream(track) as unknown as MediaStream,
    );
    await waitUntil(() => fetchImpl.mock.calls.length === 1);
    const signal = fetchImpl.mock.calls[0][1].signal as AbortSignal;

    exchange.destroy();

    expect(signal.aborted).toBe(true);
    expect(peer.close).toHaveBeenCalledTimes(1);
    expect(track.stop).toHaveBeenCalledTimes(1);
    response.resolve(jsonResponse({ code: 0, type: 'answer', sdp: 'v=0\r\na=late\r\n' }));
    await expect(publishing).resolves.toBe('stale');
  });

  it('still stops the microphone when peer.close throws during destroy', async () => {
    const peer = new FakePeerConnection();
    peer.close.mockImplementation(() => {
      throw new Error('browser close detail');
    });
    const track = new FakeTrack();
    const { exchange } = createExchange({ peers: [peer] });
    await exchange.publish(
      'https://media.example.test/webrtc?token=private',
      new FakeStream(track) as unknown as MediaStream,
    );

    expect(() => exchange.destroy()).not.toThrow();
    expect(track.stop).toHaveBeenCalledTimes(1);
  });
});
