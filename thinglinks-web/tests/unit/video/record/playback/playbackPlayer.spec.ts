import { PlayUrlResolutionError } from '/@/components/video/player/resolvePlayUrl';
import type { PlaybackResultVO } from '/@/api/video/record/model/playbackModel';
import {
  destroyPlaybackPlayer,
  getPlaybackPlayerTypeForMode,
  getPlaybackPlayerTypes,
  resolveDevicePlaybackSelection,
  resolveDevicePlaybackUrl,
  toPlaybackSeekOffset,
} from '/@/views/video/record/playback/playbackPlayer';

function streamUrl(url: string) {
  const parsed = new URL(url);
  return {
    protocol: parsed.protocol.slice(0, -1),
    host: parsed.hostname,
    port: Number(
      parsed.port || (parsed.protocol === 'https:' || parsed.protocol === 'wss:' ? 443 : 80),
    ),
    file: `${parsed.pathname}${parsed.search}`,
    url,
  };
}

function playbackResult(urls: Partial<PlaybackResultVO>): PlaybackResultVO {
  return {
    deviceIdentification: 'device-1',
    channelIdentification: 'channel-1',
    app: 'rtp',
    stream: 'stream-1',
    mediaServerIp: '192.0.2.10',
    startTime: '2026-08-30 01:00:00',
    endTime: '2026-08-30 02:00:00',
    callId: 'call-1',
    ...urls,
  };
}

describe('playback player integration', () => {
  it.each([
    ['jessibuca', 'wssFlv', 'wss://media.example.test/rtp/stream.live.flv?token=A%2BB%3D'],
    ['flv', 'httpsFlv', 'https://media.example.test/rtp/stream.live.flv?token=A%2BB%3D'],
    ['hls', 'httpsHls', 'https://media.example.test/rtp/stream/hls.m3u8?token=A%2BB%3D'],
  ] as const)(
    'uses the exact secure device %s URL without rebuilding its query',
    (playerType, field, exact) => {
      const result = playbackResult({ [field]: streamUrl(exact) });

      expect(resolveDevicePlaybackUrl(result, playerType, 'https:')).toBe(exact);
    },
  );

  it('does not rewrite a plaintext device WS-FLV URL on an HTTPS page', () => {
    const result = playbackResult({
      wsFlv: streamUrl('ws://media.example.test/rtp/stream.live.flv?token=plain'),
    });

    expect(() => resolveDevicePlaybackUrl(result, 'jessibuca', 'https:')).toThrow(
      expect.objectContaining<Partial<PlayUrlResolutionError>>({
        code: 'MISSING_URL',
        field: 'wssFlv',
      }),
    );
  });

  it('recovers from a missing current-player URL by selecting an exact valid rtcs endpoint', () => {
    const exact = 'https://media.example.test/index/api/webrtc?app=rtp&stream=s%2F1&token=A%2BB';
    const result = playbackResult({
      wssFlv: null,
      rtcs: streamUrl(exact),
    });

    expect(resolveDevicePlaybackSelection(result, 'jessibuca', 'https:')).toEqual({
      playerType: 'webrtc',
      url: exact,
      recovered: true,
    });
  });

  it('falls back from a saved HLS choice to the exact URL-backed Jessibuca type', () => {
    const exact = 'ws://media.example.test/rtp/stream.live.flv?token=A%2BB';
    const result = playbackResult({
      hls: null,
      wsFlv: streamUrl(exact),
      rtc: null,
    });

    expect(resolveDevicePlaybackSelection(result, 'hls', 'http:')).toEqual({
      playerType: 'jessibuca',
      url: exact,
      recovered: true,
    });
  });

  it('keeps nullable URLs as a typed recoverable contract failure when RTC is unavailable', () => {
    const result = playbackResult({ wssFlv: null, rtcs: null });

    expect(() => resolveDevicePlaybackSelection(result, 'jessibuca', 'https:')).toThrow(
      expect.objectContaining<Partial<PlayUrlResolutionError>>({
        code: 'MISSING_URL',
        field: 'wssFlv',
      }),
    );
  });

  it('does not swallow non-resolver failures while checking selector availability', () => {
    const unexpected = new Error('programming failure');
    const result = playbackResult({});
    Object.defineProperty(result, 'rtcs', {
      get() {
        throw unexpected;
      },
    });

    expect(() => getPlaybackPlayerTypes('device', result, 'https:')).toThrow(unexpected);
  });

  it('exposes WebRTC for device playback on HTTPS only when an exact rtcs URL is valid', () => {
    const exact = 'https://media.example.test/index/api/webrtc?app=rtp&stream=a%2Fb&token=A%2BB%3D';
    const result = playbackResult({ rtcs: streamUrl(exact) });

    expect(getPlaybackPlayerTypes('device', result, 'https:')).toContain('webrtc');
    expect(resolveDevicePlaybackUrl(result, 'webrtc', 'https:')).toBe(exact);
  });

  it('does not expose or rewrite an insecure rtc URL on an HTTPS page', () => {
    const result = playbackResult({
      rtc: streamUrl('http://media.example.test/index/api/webrtc?token=plain'),
    });

    expect(getPlaybackPlayerTypes('device', result, 'https:')).not.toContain('webrtc');
    expect(() => resolveDevicePlaybackUrl(result, 'webrtc', 'https:')).toThrow(
      expect.objectContaining<Partial<PlayUrlResolutionError>>({
        code: 'MISSING_URL',
        field: 'rtcs',
      }),
    );
  });

  it('exposes WebRTC for device playback on HTTP only with the exact rtc URL', () => {
    const exact = 'http://media.example.test/index/api/webrtc?app=rtp&stream=stream-1&token=x%2By';
    const result = playbackResult({ rtc: streamUrl(exact) });

    expect(getPlaybackPlayerTypes('device', result, 'http:')).toContain('webrtc');
    expect(resolveDevicePlaybackUrl(result, 'webrtc', 'http:')).toBe(exact);
  });

  it('offers only player types backed by an actual device playback URL', () => {
    const result = playbackResult({
      rtc: streamUrl('http://media.example.test/index/api/webrtc?app=rtp&stream=stream-1'),
    });

    expect(getPlaybackPlayerTypes('device', result, 'http:')).toEqual(['webrtc']);
  });

  it('never exposes WebRTC in cloud-file mode even when device RTC URLs exist', () => {
    const result = playbackResult({
      rtc: streamUrl('http://media.example.test/index/api/webrtc'),
      rtcs: streamUrl('https://media.example.test/index/api/webrtc'),
    });

    expect(getPlaybackPlayerTypes('cloud', result, 'https:')).toEqual(['jessibuca', 'flv', 'hls']);
  });

  it('destroys the wrapper and resets WebRTC when switching from device to cloud mode', async () => {
    const wrapper = { destroy: jest.fn() };

    await destroyPlaybackPlayer(wrapper);

    expect(wrapper.destroy).toHaveBeenCalledTimes(1);
    expect(getPlaybackPlayerTypeForMode('cloud', 'webrtc')).toBe('jessibuca');
  });

  it('converts the timeline clock into a non-negative offset from playback start', () => {
    expect(toPlaybackSeekOffset(3690, 3600)).toBe(90);
    expect(toPlaybackSeekOffset(3590, 3600)).toBe(0);
  });
});

describe('playback URL error copy', () => {
  it('keeps the missing-URL state translated in every supported locale', async () => {
    const [{ default: zhCN }, { default: enUS }, { default: ja }] = await Promise.all([
      import('/@/locales/lang/zh-CN/video/player'),
      import('/@/locales/lang/en-US/video/player'),
      import('/@/locales/lang/ja/video/player'),
    ]);

    expect([zhCN.missingUrl, enUS.missingUrl, ja.missingUrl]).toEqual([
      expect.any(String),
      expect.any(String),
      expect.any(String),
    ]);
    expect(zhCN.missingUrl).not.toBe(enUS.missingUrl);
    expect(ja.missingUrl).not.toBe(enUS.missingUrl);
  });
});
