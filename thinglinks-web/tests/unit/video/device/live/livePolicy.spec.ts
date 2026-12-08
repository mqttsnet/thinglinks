import {
  canUseGlobalWebRtc,
  getTalkDisabledReason,
  type GridCell,
  type StreamSource,
} from '/@/views/video/device/live/types';

function channel(overrides: Partial<StreamSource> = {}): StreamSource {
  return {
    sourceType: 'channel',
    deviceIdentification: 'device-1',
    channelIdentification: 'channel-1',
    talkCapability: true,
    accessProtocol: 'GB28181',
    ...overrides,
  };
}

function occupiedCell(
  index: number,
  source: StreamSource,
  streamInfo: Record<string, unknown>,
): GridCell {
  return {
    index,
    loadGeneration: 0,
    playerToken: 'load-1',
    transitionToken: 0,
    source,
    playUrl: 'https://media.example.invalid/live.flv',
    status: 'playing',
    errorMsg: '',
    streamInfo,
    mediaReady: true,
  };
}

describe('live talk eligibility policy', () => {
  describe('GB28181', () => {
    it.each([
      ['an empty cell', null, 'playing', true, 'unsupported-channel'],
      ['a proxy source', { sourceType: 'proxy' }, 'playing', true, 'unsupported-channel'],
      [
        'a channel the catalog reports as talk-incapable',
        channel({ talkCapability: false }),
        'playing',
        true,
        'unsupported-channel',
      ],
      ['a preview that is not playing', channel(), 'loading', true, 'preview-not-playing'],
      ['a preview without decoded media', channel(), 'playing', false, 'media-not-ready'],
    ] as const)(
      'disables talk for %s with an exact reason',
      (_caseName, source, status, mediaReady, expected) => {
        expect(getTalkDisabledReason(source as StreamSource | null, status, mediaReady)).toBe(
          expected,
        );
      },
    );

    it('enables talk only for a capable playing channel with real media', () => {
      expect(getTalkDisabledReason(channel(), 'playing', true)).toBeNull();
    });

    it('blocks talk while exact transition cleanup is in progress', () => {
      expect(getTalkDisabledReason(channel(), 'playing', true, true)).toBe('preview-not-playing');
    });

    it('keeps its own preconditions even when the device capability says talk is supported', () => {
      // 设备能力位是给「没有按通道上报」的协议兜底的，不该把国标的通道能力位与在播前提顶掉
      expect(getTalkDisabledReason(channel({ talkCapability: false }), 'playing', true, false, true)).toBe(
        'unsupported-channel',
      );
      expect(getTalkDisabledReason(channel(), 'loading', true, false, true)).toBe(
        'preview-not-playing',
      );
    });

    it('treats a lowercase protocol value as a non-GB28181 protocol', () => {
      // 接入协议取值由服务端给定，只认精确值；拼写不同一律走设备能力位那条路
      expect(getTalkDisabledReason(channel({ accessProtocol: 'gb28181' }), 'playing', true)).toBe(
        'protocol-no-talk',
      );
    });
  });

  describe('protocols without a per-channel talk flag', () => {
    const jt1078 = (overrides: Partial<StreamSource> = {}) =>
      channel({ accessProtocol: 'JT1078', talkCapability: undefined, ...overrides });

    it.each([
      ['the capability has not been read yet', null],
      ['the device reports no talk support', false],
    ] as const)('disables talk when %s', (_caseName, deviceTalkSupported) => {
      expect(getTalkDisabledReason(jt1078(), 'playing', true, false, deviceTalkSupported)).toBe(
        'protocol-no-talk',
      );
    });

    it('enables talk on the device capability alone, without a preview', () => {
      // 车载终端的对讲是平台按 0x9101 单独建的一路音频链路，不复用在播的那一路，
      // 拿国标的「先起预览」当前提会让功能做好了也点不到
      expect(getTalkDisabledReason(jt1078(), 'empty', false, false, true)).toBeNull();
      expect(getTalkDisabledReason(jt1078(), 'loading', false, true, true)).toBeNull();
    });

    it('does not require the catalog talk flag these protocols never report', () => {
      expect(
        getTalkDisabledReason(jt1078({ talkCapability: false }), 'playing', true, false, true),
      ).toBeNull();
    });

    it('still rejects sources that are not device channels', () => {
      expect(
        getTalkDisabledReason({ sourceType: 'proxy' } as StreamSource, 'playing', true, false, true),
      ).toBe('unsupported-channel');
    });
  });
});

describe('global WebRTC selection policy', () => {
  const secureRtc = { rtcs: { url: 'https://media.example.invalid/index/api/webrtc' } };

  it('allows a secure RTC selection when every occupied cell is an RTC-capable channel', () => {
    const cells = [
      occupiedCell(0, channel(), secureRtc),
      occupiedCell(1, channel({ channelIdentification: 'channel-2' }), secureRtc),
      {
        ...occupiedCell(2, channel({ channelIdentification: 'unused' }), secureRtc),
        source: null,
        mediaReady: false,
      },
    ];

    expect(canUseGlobalWebRtc(cells, 'https:')).toBe(true);
  });

  it('allows the exact plain RTC endpoint on an HTTP page', () => {
    const cells = [
      occupiedCell(0, channel(), {
        rtc: { url: 'http://media.example.invalid/index/api/webrtc' },
      }),
    ];

    expect(canUseGlobalWebRtc(cells, 'http:')).toBe(true);
  });

  it.each([
    [
      'a proxy cell',
      [occupiedCell(0, { sourceType: 'proxy', proxyId: 'proxy-1' }, secureRtc)],
      'https:',
    ],
    [
      'a push cell',
      [occupiedCell(0, { sourceType: 'push', pushId: 'push-1' }, secureRtc)],
      'https:',
    ],
    ['a missing secure RTC URL', [occupiedCell(0, channel(), {})], 'https:'],
    [
      'a mixed-content RTC URL',
      [
        occupiedCell(0, channel(), {
          rtcs: { url: 'http://media.example.invalid/index/api/webrtc' },
        }),
      ],
      'https:',
    ],
    ['an empty grid', [], 'https:'],
  ] as const)('rejects WebRTC for %s', (_caseName, cells, protocol) => {
    expect(canUseGlobalWebRtc(cells as unknown as GridCell[], protocol)).toBe(false);
  });
});
