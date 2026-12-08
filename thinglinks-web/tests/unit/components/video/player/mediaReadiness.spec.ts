import { flushPromises, mount } from '@vue/test-utils';
import FlvPlayer from '/@/components/video/player/FlvPlayer.vue';
import HlsPlayer from '/@/components/video/player/HlsPlayer.vue';
import JessibucaPlayer from '/@/components/video/player/JessibucaPlayer.vue';
import NativePlayer from '/@/components/video/player/NativePlayer.vue';

jest.mock('/@/components/video/player/playerLoaders', () => ({
  loadFlvLibrary: () =>
    Promise.resolve({
      isSupported: () => true,
    }),
  loadHlsLibrary: () =>
    Promise.resolve({
      isSupported: () => true,
    }),
}));

class FakeJessibuca {
  static instances: FakeJessibuca[] = [];
  private readonly handlers = new Map<string, (...args: any[]) => void>();

  constructor() {
    FakeJessibuca.instances.push(this);
  }

  on(event: string, handler: (...args: any[]) => void) {
    this.handlers.set(event, handler);
  }

  emit(event: string, ...args: any[]) {
    this.handlers.get(event)?.(...args);
  }

  close() {}
  play() {}
  pause() {}
  destroy() {
    return Promise.resolve();
  }
}

describe('media player readiness events', () => {
  it.each([
    ['FLV', FlvPlayer],
    ['HLS', HlsPlayer],
    ['native video', NativePlayer],
  ])('%s waits for the real video playing event before mediaReady', async (_name, component) => {
    const wrapper = mount(component, { props: { url: '' } });
    await flushPromises();
    expect(wrapper.emitted('mediaReady')).toBeUndefined();

    await wrapper.find('video').trigger('playing');
    expect(wrapper.emitted('playing')).toHaveLength(1);
    expect(wrapper.emitted('mediaReady')).toHaveLength(1);

    await wrapper.find('video').trigger('stalled');
    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(1);

    await wrapper.setProps({ url: 'https://media.example.test/next' });
    await wrapper.vm.$nextTick();
    expect(wrapper.emitted('mediaUnavailable')?.length || 0).toBeGreaterThan(1);
    wrapper.unmount();
  });

  it('Jessibuca maps its real play/pause/error lifecycle to readiness', async () => {
    FakeJessibuca.instances = [];
    Object.defineProperty(window, 'JessibucaPro', { configurable: true, value: undefined });
    Object.defineProperty(window, 'Jessibuca', { configurable: true, value: FakeJessibuca });
    const wrapper = mount(JessibucaPlayer, { props: { url: '' } });
    await flushPromises();
    const player = FakeJessibuca.instances[0];

    player.emit('play');
    await wrapper.vm.$nextTick();
    expect(wrapper.emitted('playing')).toHaveLength(1);
    expect(wrapper.emitted('mediaReady')).toHaveLength(1);

    player.emit('pause');
    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(1);
    player.emit('error', new Error('stream failed'));
    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(2);

    await wrapper.setProps({ url: 'ws://media.example.test/next' });
    expect(wrapper.emitted('mediaUnavailable')?.length || 0).toBeGreaterThan(2);
    wrapper.unmount();
  });

  it.each([
    ['FLV', FlvPlayer],
    ['HLS', HlsPlayer],
    ['native video', NativePlayer],
  ])('%s clears readiness on a media-element error', async (_name, component) => {
    const wrapper = mount(component, { props: { url: '' } });
    await flushPromises();
    await wrapper.find('video').trigger('playing');
    await wrapper.find('video').trigger('error');

    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(1);
    wrapper.unmount();
  });

  it('native exposed play clears readiness before applying a different URL', async () => {
    const wrapper = mount(NativePlayer, { props: { url: '' } });
    await wrapper.find('video').trigger('playing');

    await (wrapper.vm as unknown as { play: (url: string) => Promise<void> }).play(
      'https://media.example.test/next.mp4',
    );
    expect(wrapper.emitted('mediaUnavailable')).toHaveLength(1);
    wrapper.unmount();
  });
});
