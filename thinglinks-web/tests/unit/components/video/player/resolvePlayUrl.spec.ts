import { PlayUrlResolutionError, resolvePlayUrl } from '/@/components/video/player/resolvePlayUrl';

describe('resolvePlayUrl', () => {
  const urls = {
    rtc: { url: 'http://media.example.test/index/api/webrtc?app=rtp&stream=34020000001320000001' },
    rtcs: {
      url: 'https://media.example.test/index/api/webrtc?app=rtp&stream=34020000001320000001',
    },
    flv: { url: 'http://media.example.test/rtp/stream.live.flv?token=plain' },
    httpsFlv: { url: 'https://media.example.test/rtp/stream.live.flv?token=secure' },
    wsFlv: { url: 'ws://media.example.test/rtp/stream.live.flv?token=plain' },
    wssFlv: { url: 'wss://media.example.test/rtp/stream.live.flv?token=secure' },
    hls: { url: 'http://media.example.test/rtp/stream/hls.m3u8?token=plain' },
    httpsHls: { url: 'https://media.example.test/rtp/stream/hls.m3u8?token=secure' },
  };

  it.each([
    ['webrtc', 'https:', urls.rtcs.url],
    ['jessibuca', 'https:', urls.wssFlv.url],
    ['flv', 'https:', urls.httpsFlv.url],
    ['hls', 'https:', urls.httpsHls.url],
    ['webrtc', 'http:', urls.rtc.url],
    ['jessibuca', 'http:', urls.wsFlv.url],
    ['flv', 'http:', urls.flv.url],
    ['hls', 'http:', urls.hls.url],
  ] as const)('selects the exact %s URL on %s pages', (playerType, pageProtocol, expected) => {
    expect(resolvePlayUrl({ playerType, pageProtocol, urls })).toBe(expected);
  });

  it('preserves the backend URL byte-for-byte including its query', () => {
    const exact = 'https://[2001:db8::9]:8443/index/api/webrtc?app=rtp&stream=a%2Fb&token=A%2BB%3D';
    expect(
      resolvePlayUrl({
        playerType: 'webrtc',
        pageProtocol: 'https:',
        urls: { rtcs: exact },
      }),
    ).toBe(exact);
  });

  it('never falls back from an HTTPS page to a plaintext field', () => {
    expect(() =>
      resolvePlayUrl({
        playerType: 'webrtc',
        pageProtocol: 'https:',
        urls: { rtc: urls.rtc },
      }),
    ).toThrow(expect.objectContaining({ code: 'MISSING_URL', field: 'rtcs' }));
  });

  it('never falls back from an HTTP page to a secure field', () => {
    expect(() =>
      resolvePlayUrl({
        playerType: 'webrtc',
        pageProtocol: 'http:',
        urls: { rtcs: urls.rtcs },
      }),
    ).toThrow(expect.objectContaining({ code: 'MISSING_URL', field: 'rtc' }));
  });

  it.each([
    ['webrtc', 'rtcs', 'http://media.example.test/index/api/webrtc'],
    ['jessibuca', 'wssFlv', 'ws://media.example.test/live.flv'],
    ['flv', 'httpsFlv', 'http://media.example.test/live.flv'],
    ['hls', 'httpsHls', 'http://media.example.test/live.m3u8'],
  ] as const)(
    'rejects a wrong secure scheme for %s without rewriting it',
    (playerType, field, value) => {
      expect(() =>
        resolvePlayUrl({
          playerType,
          pageProtocol: 'https:',
          urls: { [field]: value },
        }),
      ).toThrow(expect.objectContaining({ code: 'INVALID_SCHEME', field }));
    },
  );

  it('returns a typed error rather than a blank URL', () => {
    try {
      resolvePlayUrl({ playerType: 'hls', pageProtocol: 'http:', urls: {} });
      throw new Error('expected resolver to fail');
    } catch (error) {
      expect(error).toBeInstanceOf(PlayUrlResolutionError);
      expect(error).toMatchObject({ code: 'MISSING_URL', field: 'hls' });
    }
  });

  it.each([
    ['webrtc', 'rtcs', 'https://'],
    ['jessibuca', 'wssFlv', 'wss://'],
    ['flv', 'httpsFlv', 'https:media.example.test/live.flv'],
  ] as const)(
    'rejects a non-absolute or hostless %s URL as INVALID_URL',
    (playerType, field, value) => {
      expect(() =>
        resolvePlayUrl({
          playerType,
          pageProtocol: 'https:',
          urls: { [field]: value },
        }),
      ).toThrow(expect.objectContaining({ code: 'INVALID_URL', field }));
    },
  );

  it('returns typed errors for unsupported runtime protocols and player types', () => {
    expect(() =>
      resolvePlayUrl({
        playerType: 'webrtc',
        pageProtocol: 'ftp:' as any,
        urls,
      }),
    ).toThrow(expect.objectContaining({ code: 'UNSUPPORTED_PAGE_PROTOCOL' }));
    expect(() =>
      resolvePlayUrl({
        playerType: 'native' as any,
        pageProtocol: 'https:',
        urls,
      }),
    ).toThrow(expect.objectContaining({ code: 'UNSUPPORTED_PLAYER_TYPE' }));
  });
});
