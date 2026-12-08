import { beforeEach, describe, expect, it, jest } from '@jest/globals';
import { flushPromises, mount } from '@vue/test-utils';
import FlvPlayer from '/@/components/video/player/FlvPlayer.vue';
import HlsPlayer from '/@/components/video/player/HlsPlayer.vue';

const mockLoadFlvLibrary = jest.fn<unknown, unknown[]>();
const mockLoadHlsLibrary = jest.fn<unknown, unknown[]>();

jest.mock('/@/components/video/player/playerLoaders', () => ({
  loadFlvLibrary: (...args: unknown[]) => mockLoadFlvLibrary(...args),
  loadHlsLibrary: (...args: unknown[]) => mockLoadHlsLibrary(...args),
}));

class Deferred<T> {
  readonly promise: Promise<T>;
  private resolvePromise!: (value: T) => void;

  constructor() {
    this.promise = new Promise<T>((resolve) => {
      this.resolvePromise = resolve;
    });
  }

  resolve(value: T): void {
    this.resolvePromise(value);
  }
}

function exposedPlayer(wrapper: ReturnType<typeof mount>): {
  play: (url: string) => Promise<void>;
} {
  return wrapper.vm as unknown as { play: (url: string) => Promise<void> };
}

describe('lazy player lifecycle fencing', () => {
  beforeEach(() => {
    mockLoadFlvLibrary.mockReset();
    mockLoadHlsLibrary.mockReset();
  });

  it('lets only the latest FLV play survive a shared lazy import and clears an empty URL', async () => {
    const library = new Deferred<any>();
    const players: any[] = [];
    const createPlayer = jest.fn((source: { url: string }) => {
      const handlers = new Map<string, (...args: unknown[]) => void>();
      const player = {
        source,
        handlers,
        attachMediaElement: jest.fn(),
        load: jest.fn(),
        pause: jest.fn(),
        unload: jest.fn(),
        detachMediaElement: jest.fn(),
        destroy: jest.fn(),
        on: jest.fn((event: string, handler: (...args: unknown[]) => void) => {
          handlers.set(event, handler);
        }),
      };
      players.push(player);
      return player;
    });
    mockLoadFlvLibrary.mockReturnValue(library.promise);
    const wrapper = mount(FlvPlayer, { props: { url: '' } });

    void exposedPlayer(wrapper).play('https://media.example.test/a.flv');
    void exposedPlayer(wrapper).play('https://media.example.test/b.flv');
    library.resolve({ isSupported: () => true, createPlayer, Events: { ERROR: 'error' } });
    await flushPromises();

    expect(createPlayer).toHaveBeenCalledTimes(1);
    expect(players[0].source.url).toBe('https://media.example.test/b.flv');

    await wrapper.setProps({ url: 'https://media.example.test/c.flv' });
    await flushPromises();
    const latestPlayer = players[players.length - 1];
    const unavailableBeforeLateError = wrapper.emitted('mediaUnavailable')?.length || 0;
    const errorsBeforeLateError = wrapper.emitted('error')?.length || 0;
    players[0].handlers.get('error')?.(new Error('late A error'));
    expect(wrapper.emitted('mediaUnavailable')?.length || 0).toBe(unavailableBeforeLateError);
    expect(wrapper.emitted('error')?.length || 0).toBe(errorsBeforeLateError);

    await wrapper.setProps({ url: '' });
    await flushPromises();
    expect(latestPlayer.destroy).toHaveBeenCalledTimes(1);
    expect(wrapper.emitted('mediaUnavailable')).toBeDefined();
    wrapper.unmount();
  });

  it('lets only the latest HLS play survive a shared lazy import and clears an empty URL', async () => {
    const library = new Deferred<any>();
    const instances: any[] = [];
    class FakeHls {
      static isSupported = () => true;
      static Events = { MANIFEST_PARSED: 'parsed', ERROR: 'error' };
      readonly loadSource = jest.fn();
      readonly attachMedia = jest.fn();
      readonly on = jest.fn();
      readonly destroy = jest.fn();

      constructor() {
        instances.push(this);
      }
    }
    mockLoadHlsLibrary.mockReturnValue(library.promise);
    const wrapper = mount(HlsPlayer, { props: { url: '' } });

    void exposedPlayer(wrapper).play('https://media.example.test/a.m3u8');
    void exposedPlayer(wrapper).play('https://media.example.test/b.m3u8');
    expect(wrapper.get('video').element.hasAttribute('src')).toBe(false);
    library.resolve(FakeHls);
    await flushPromises();

    expect(instances).toHaveLength(1);
    expect(instances[0].loadSource).toHaveBeenCalledWith('https://media.example.test/b.m3u8');

    await wrapper.setProps({ url: 'https://media.example.test/c.m3u8' });
    await flushPromises();
    const latestInstance = instances[instances.length - 1];
    await wrapper.setProps({ url: '' });
    await flushPromises();
    expect(latestInstance.destroy).toHaveBeenCalledTimes(1);
    expect(wrapper.emitted('mediaUnavailable')).toBeDefined();
    wrapper.unmount();
  });

  it('releases the native HLS source when the URL is cleared', async () => {
    const wrapper = mount(HlsPlayer, { props: { url: '' } });
    const video = wrapper.get('video').element;
    jest.spyOn(video, 'canPlayType').mockReturnValue('probably');
    const load = jest.spyOn(video, 'load').mockImplementation(() => {});

    await wrapper.setProps({ url: 'https://media.example.test/native.m3u8' });
    expect(video.getAttribute('src')).toBe('https://media.example.test/native.m3u8');
    expect(load).not.toHaveBeenCalled();

    await wrapper.setProps({ url: '' });
    expect(video.hasAttribute('src')).toBe(false);
    expect(load).toHaveBeenCalledTimes(1);
    wrapper.unmount();
    expect(load).toHaveBeenCalledTimes(1);
  });
});
