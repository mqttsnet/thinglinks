import { flushPromises, mount } from '@vue/test-utils';
import VideoPlayer from '/@/components/video/player/VideoPlayer.vue';
import { loadFlvLibrary, loadHlsLibrary } from '/@/components/video/player/playerLoaders';

jest.mock('/@/components/Icon', () => ({
  Icon: { template: '<span aria-hidden="true" />' },
}));

jest.mock('/@/hooks/web/useI18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}));

jest.mock('/@/components/video/player/playerLoaders', () => ({
  loadFlvLibrary: jest.fn(),
  loadHlsLibrary: jest.fn(),
}));

class SmokeJessibuca {
  on() {}
  destroy() {
    return Promise.resolve();
  }
}

describe('VideoPlayer Vue SFC harness', () => {
  it('mounts the real WebRTC player without starting a network exchange when the URL is empty', () => {
    const fetchSpy = jest.fn();
    Object.defineProperty(window, 'fetch', {
      configurable: true,
      value: fetchSpy,
    });
    const wrapper = mount(VideoPlayer, {
      props: {
        playerType: 'webrtc',
        url: '',
      },
      global: {
        stubs: {
          ASpin: true,
        },
      },
    });

    expect(wrapper.find('.webrtc-player').exists()).toBe(true);
    expect(fetchSpy).not.toHaveBeenCalled();
    wrapper.unmount();
  });

  it('keeps FLV and HLS package imports idle on the default Jessibuca route', async () => {
    Object.defineProperty(window, 'JessibucaPro', { configurable: true, value: undefined });
    Object.defineProperty(window, 'Jessibuca', { configurable: true, value: SmokeJessibuca });

    const wrapper = mount(VideoPlayer, { props: { url: '' } });
    await flushPromises();

    expect(loadFlvLibrary).not.toHaveBeenCalled();
    expect(loadHlsLibrary).not.toHaveBeenCalled();
    expect(wrapper.find('.jessibuca-player').exists()).toBe(true);
    wrapper.unmount();
  });

  it('clears media readiness before switching player type', async () => {
    Object.defineProperty(window, 'JessibucaPro', { configurable: true, value: undefined });
    Object.defineProperty(window, 'Jessibuca', { configurable: true, value: SmokeJessibuca });
    const wrapper = mount(VideoPlayer, { props: { url: '' } });
    await flushPromises();

    await wrapper.setProps({ playerType: 'native' });
    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(1);
    wrapper.unmount();
  });
});
