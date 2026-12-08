import { loadFlvLibrary, loadHlsLibrary } from '/@/components/video/player/playerLoaders';

describe('package player loaders', () => {
  it('caches the FLV package import promise', () => {
    expect(loadFlvLibrary()).toBe(loadFlvLibrary());
  });

  it('caches the HLS package import promise', () => {
    expect(loadHlsLibrary()).toBe(loadHlsLibrary());
  });
});
