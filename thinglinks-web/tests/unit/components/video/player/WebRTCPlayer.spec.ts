import { flushPromises, mount } from '@vue/test-utils';
import WebRTCPlayer from '/@/components/video/player/WebRTCPlayer.vue';

jest.mock('/@/components/Icon', () => ({
  Icon: { template: '<span aria-hidden="true" />' },
}));

jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}));

const OFFER = ['v=0', 'm=audio 9 UDP/TLS/RTP/SAVPF 8', 'a=rtpmap:8 PCMA/8000', ''].join('\r\n');
const fetchMock = jest.fn();

async function waitFor(predicate: () => boolean): Promise<void> {
  for (let attempt = 0; attempt < 20; attempt += 1) {
    await flushPromises();
    if (predicate()) return;
  }
  throw new Error('Timed out waiting for WebRTC player state');
}

class ComponentPeerConnection {
  static instances: ComponentPeerConnection[] = [];
  localDescription: RTCSessionDescriptionInit | null = null;
  iceGatheringState: RTCIceGatheringState = 'complete';
  iceConnectionState: RTCIceConnectionState = 'new';
  onicegatheringstatechange: (() => void) | null = null;
  oniceconnectionstatechange: (() => void) | null = null;
  ontrack: ((event: RTCTrackEvent) => void) | null = null;
  readonly close = jest.fn();
  readonly setRemoteDescription = jest.fn(async () => undefined);

  constructor() {
    ComponentPeerConnection.instances.push(this);
  }

  addTransceiver() {
    return { setCodecPreferences: jest.fn() };
  }

  async createOffer() {
    return { type: 'offer' as const, sdp: OFFER };
  }

  async setLocalDescription(description: RTCSessionDescriptionInit) {
    this.localDescription = description;
  }
}

describe('WebRTCPlayer', () => {
  beforeEach(() => {
    ComponentPeerConnection.instances = [];
    fetchMock.mockReset();
    Object.defineProperty(globalThis, 'fetch', {
      configurable: true,
      value: fetchMock,
    });
    Object.defineProperty(globalThis, 'RTCPeerConnection', {
      configurable: true,
      value: ComponentPeerConnection,
    });
    Object.defineProperty(globalThis, 'RTCRtpReceiver', {
      configurable: true,
      value: {
        getCapabilities: () => ({
          codecs: [{ mimeType: 'audio/PCMA', clockRate: 8000, channels: 1 }],
        }),
      },
    });
  });

  it('uses the strict adapter and emits mediaReady only after an attached track and connected ICE', async () => {
    fetchMock.mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({ code: 0, type: 'answer', sdp: 'v=0\r\na=answer\r\n' }),
    });
    const wrapper = mount(WebRTCPlayer, {
      props: { url: 'https://media.example.test/webrtc?token=opaque', height: 320 },
      global: { stubs: { ASpin: true } },
    });
    await flushPromises();

    expect(ComponentPeerConnection.instances).toHaveLength(1);
    expect(fetchMock).toHaveBeenCalledWith(
      'https://media.example.test/webrtc?token=opaque',
      expect.objectContaining({
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: OFFER,
      }),
    );
    expect(wrapper.emitted('ready')).toHaveLength(1);
    expect(wrapper.emitted('mediaReady')).toBeUndefined();

    const peer = ComponentPeerConnection.instances[0];
    const stream = {} as MediaStream;
    peer.ontrack?.({ streams: [stream] } as RTCTrackEvent);
    expect(wrapper.emitted('mediaReady')).toBeUndefined();
    peer.iceConnectionState = 'connected';
    peer.oniceconnectionstatechange?.();
    await wrapper.vm.$nextTick();

    expect(wrapper.emitted('mediaReady')).toHaveLength(1);
    await wrapper.find('video').trigger('playing');
    expect(wrapper.emitted('playing')).toHaveLength(1);
    expect(wrapper.emitted('play')).toHaveLength(1);

    await wrapper.find('video').trigger('stalled');
    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(1);
    await wrapper.find('video').trigger('playing');
    expect(wrapper.emitted('mediaReady')).toHaveLength(2);

    peer.iceConnectionState = 'disconnected';
    peer.oniceconnectionstatechange?.();
    await wrapper.vm.$nextTick();
    expect(wrapper.text()).toContain('video.player.webrtc.disconnected');
    peer.iceConnectionState = 'connected';
    peer.oniceconnectionstatechange?.();
    await wrapper.vm.$nextTick();
    expect(wrapper.emitted('mediaReady')).toHaveLength(3);
    expect(wrapper.find('.webrtc-player__error').exists()).toBe(false);
    wrapper.unmount();
  });

  it('renders a safe typed error and never exposes the endpoint URL', async () => {
    const endpoint = 'https://media.example.test/webrtc?token=must-not-leak';
    fetchMock.mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({ code: -1, type: 'answer', sdp: '' }),
    });
    const wrapper = mount(WebRTCPlayer, {
      props: { url: endpoint },
      global: { stubs: { ASpin: true } },
    });
    await waitFor(() => (wrapper.emitted('error')?.length ?? 0) === 1);
    await wrapper.vm.$nextTick();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(wrapper.emitted('error')).toHaveLength(1);
    expect(wrapper.find('.webrtc-player__error').exists()).toBe(true);
    expect(wrapper.text()).toContain('video.player.webrtc.invalidAnswer');
    expect(wrapper.text()).not.toContain(endpoint);
    expect(JSON.stringify(wrapper.emitted('error'))).not.toContain(endpoint);
    wrapper.unmount();
  });

  it('shows a visible missing URL state without making a request', async () => {
    const wrapper = mount(WebRTCPlayer, {
      props: { url: '' },
      global: { stubs: { ASpin: true } },
    });
    await flushPromises();

    expect(wrapper.text()).toContain('video.player.missingUrl');
    expect(fetchMock).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('does not label a valid URL as missing when autoplay is disabled', async () => {
    const wrapper = mount(WebRTCPlayer, {
      props: { url: 'https://media.example.test/one', autoplay: false },
      global: { stubs: { ASpin: true } },
    });
    await wrapper.setProps({ url: 'https://media.example.test/two' });
    await flushPromises();

    expect(fetchMock).not.toHaveBeenCalled();
    expect(wrapper.find('.webrtc-player__error').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('video.player.missingUrl');
    wrapper.unmount();
  });
});
