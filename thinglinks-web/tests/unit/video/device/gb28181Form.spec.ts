import {
  buildGb28181ProtocolPatch,
  createGb28181FormState,
  isGb28181AccessProtocol,
  isValidGb28181Charset,
  isValidGb28181Version,
  packDeviceProtocolConfig,
} from '/@/views/video/device/info/gb28181Form';

describe('GB28181 device form protocol-config ownership', () => {
  it('uses display defaults for a legacy missing GB28181 node without mutating input', () => {
    const protocolConfig = {
      sipUserAgent: 'handler-owned-agent',
      gb28181: null,
    };

    const state = createGb28181FormState(protocolConfig);

    expect(state).toEqual({
      rawGb28181: {},
      values: {
        gbVersion: '2016',
        gbCharset: 'GB2312',
        subscribeCycleForCatalog: false,
        subscribeCycleForAlarm: false,
        subscribeCycleForMobilePosition: false,
        broadcastPushAfterAck: false,
        talkUsePs: true,
      },
    });
    expect(protocolConfig).toEqual({
      sipUserAgent: 'handler-owned-agent',
      gb28181: null,
    });
  });

  it('applies defaults only to nullish fields in a partial legacy node', () => {
    const state = createGb28181FormState({
      gb28181: {
        gbVersion: null,
        charset: undefined,
        subscribeCycleForCatalog: true,
        subscribeCycleForAlarm: null,
        subscribeCycleForMobilePosition: false,
        broadcastPushAfterAck: true,
        talkUsePs: null,
      },
    });

    expect(state.values).toEqual({
      gbVersion: '2016',
      gbCharset: 'GB2312',
      subscribeCycleForCatalog: true,
      subscribeCycleForAlarm: false,
      subscribeCycleForMobilePosition: false,
      broadcastPushAfterAck: true,
      talkUsePs: true,
    });
  });

  it('round-trips all 12 current GB keys plus unknown nested keys and overwrites only seven fields', () => {
    const incomingGb = {
      gbVersion: '2016' as const,
      charset: 'GB2312' as const,
      geoCoordSys: 'WGS84',
      ssrcCheck: true,
      subscribeCycleForCatalog: false,
      subscribeCycleForMobilePosition: false,
      subscribeCycleForAlarm: false,
      mobilePositionSubmissionInterval: 5,
      positionCapability: 2,
      asMessageChannel: true,
      broadcastPushAfterAck: false,
      talkUsePs: true,
      futureVendorKey: {
        enabled: true,
        values: ['alpha', 'beta'],
      },
    };
    const state = createGb28181FormState({ gb28181: incomingGb });

    expect(state.rawGb28181).toEqual(incomingGb);
    expect(state.rawGb28181).not.toBe(incomingGb);
    expect(state.rawGb28181.futureVendorKey).not.toBe(incomingGb.futureVendorKey);

    const patch = buildGb28181ProtocolPatch(state.rawGb28181, {
      gbVersion: '2022',
      gbCharset: 'UTF-8',
      subscribeCycleForCatalog: true,
      subscribeCycleForAlarm: true,
      subscribeCycleForMobilePosition: true,
      broadcastPushAfterAck: true,
      talkUsePs: false,
    });

    expect(patch).toEqual({
      gb28181: {
        ...incomingGb,
        gbVersion: '2022',
        charset: 'UTF-8',
        subscribeCycleForCatalog: true,
        subscribeCycleForAlarm: true,
        subscribeCycleForMobilePosition: true,
        broadcastPushAfterAck: true,
        talkUsePs: false,
      },
    });
    expect(state.rawGb28181).toEqual(incomingGb);
    expect(patch.gb28181.futureVendorKey).not.toBe(state.rawGb28181.futureVendorKey);
  });

  it('omits stale top-level fields so a concurrent fresh handler update remains mergeable', () => {
    const staleTopLevelConfig = {
      sipUserAgent: 'old-agent',
      sipContact: 'sip:old-contact@example.invalid',
      catalogSyncTime: 'old-catalog-time',
      deviceInfoSyncTime: 'old-device-info-time',
      lastKeepaliveStatus: 'ERROR',
      lastKeepaliveErrorDetail: '{"old":true}',
      lastKeepaliveErrorTime: 'old-error-time',
      streamSource: { url: 'rtsp://stale.example.invalid/stream' },
      gb28181: { geoCoordSys: 'CGCS2000' },
    };
    const state = createGb28181FormState(staleTopLevelConfig);

    const submission = packDeviceProtocolConfig(
      {
        id: 'device-1',
        accessProtocol: 'GB28181',
        protocolConfig: staleTopLevelConfig,
        ...state.values,
      },
      state.rawGb28181,
    );

    expect(submission).toEqual({
      id: 'device-1',
      accessProtocol: 'GB28181',
      protocolConfig: {
        gb28181: {
          geoCoordSys: 'CGCS2000',
          gbVersion: '2016',
          charset: 'GB2312',
          subscribeCycleForCatalog: false,
          subscribeCycleForAlarm: false,
          subscribeCycleForMobilePosition: false,
          broadcastPushAfterAck: false,
          talkUsePs: true,
        },
      },
    });

    const serverStateAtSave = {
      sipUserAgent: 'fresh-agent',
      catalogSyncTime: 'fresh-catalog-time',
      lastKeepaliveStatus: 'OK',
      gb28181: { gbVersion: '2016' },
    };
    const mergedByBackend = {
      ...serverStateAtSave,
      ...(submission.protocolConfig as Record<string, unknown>),
    };
    expect(mergedByBackend).toMatchObject({
      sipUserAgent: 'fresh-agent',
      catalogSyncTime: 'fresh-catalog-time',
      lastKeepaliveStatus: 'OK',
      gb28181: {
        geoCoordSys: 'CGCS2000',
        gbVersion: '2016',
        charset: 'GB2312',
      },
    });
  });

  it('does not leak the first record snapshot into a second sequential modal record', () => {
    const first = createGb28181FormState({
      gb28181: {
        gbVersion: '2022',
        charset: 'UTF-8',
        firstRecordOnly: { value: 1 },
      },
    });
    const second = createGb28181FormState({
      gb28181: {
        talkUsePs: false,
        secondRecordOnly: { value: 2 },
      },
    });

    const secondPatch = buildGb28181ProtocolPatch(second.rawGb28181, second.values);

    expect(first.rawGb28181).toHaveProperty('firstRecordOnly');
    expect(secondPatch.gb28181).not.toHaveProperty('firstRecordOnly');
    expect(secondPatch.gb28181).toMatchObject({
      secondRecordOnly: { value: 2 },
      gbVersion: '2016',
      charset: 'GB2312',
      talkUsePs: false,
    });
  });

  it.each(['RTSP', 'ONVIF'])(
    'keeps the existing %s streamSource packing contract unchanged',
    (accessProtocol) => {
      const packed = packDeviceProtocolConfig(
        {
          accessProtocol,
          streamSourceUrl: 'rtsp://example.invalid/live',
          streamSourceUsername: 'camera',
          streamSourcePath: '/live',
          streamSourceRtpType: '0',
        },
        { gbVersion: '2016' },
      );

      expect(packed).toEqual({
        accessProtocol,
        protocolConfig: {
          streamSource: {
            url: 'rtsp://example.invalid/live',
            username: 'camera',
            streamPath: '/live',
            rtpType: '0',
            // RTSP 还会无条件带上回放模板两项，见下面两条用例
            ...(accessProtocol === 'RTSP'
              ? { playbackUrlTemplate: '', playbackTimeFormat: '' }
              : {}),
          },
        },
      });
    },
  );

  it('sends a cleared RTSP playback template as an empty string so it can be turned off', () => {
    const packed = packDeviceProtocolConfig(
      {
        accessProtocol: 'RTSP',
        streamSourceUrl: 'rtsp://example.invalid/live',
        streamSourcePlaybackTemplate: '   ',
        streamSourcePlaybackTimeFormat: undefined,
      },
      { gbVersion: '2016' },
    );

    // 关键在于这两个 key 存在。缺席等于"不改动"，模板会一直留在库里，
    // 设备侧回放入口再也关不掉。
    expect(packed.protocolConfig?.streamSource).toEqual({
      url: 'rtsp://example.invalid/live',
      playbackUrlTemplate: '',
      playbackTimeFormat: '',
    });
  });

  it('packs the RTSP playback template with its placeholders untouched', () => {
    const template = 'rtsp://host:554/playback?starttime={startTime}&endtime={endTime}';
    const packed = packDeviceProtocolConfig(
      {
        accessProtocol: 'RTSP',
        streamSourcePlaybackTemplate: template,
        streamSourcePlaybackTimeFormat: "yyyyMMdd'T'HHmmss'Z'",
      },
      { gbVersion: '2016' },
    );

    expect(packed.protocolConfig?.streamSource).toEqual({
      playbackUrlTemplate: template,
      playbackTimeFormat: "yyyyMMdd'T'HHmmss'Z'",
    });
    expect(packed.streamSourcePlaybackTemplate).toBeUndefined();
    expect(packed.streamSourcePlaybackTimeFormat).toBeUndefined();
  });

  it('never packs a playback template for ONVIF, whose device playback is Profile G', () => {
    const packed = packDeviceProtocolConfig(
      {
        accessProtocol: 'ONVIF',
        streamSourceUrl: 'rtsp://example.invalid/live',
        streamSourcePlaybackTemplate: 'rtsp://host:554/playback?starttime={startTime}',
      },
      { gbVersion: '2016' },
    );

    expect(packed.protocolConfig?.streamSource).toEqual({
      url: 'rtsp://example.invalid/live',
    });
  });

  it('accepts only the frozen GB version and charset enums and exact GB28181 protocol', () => {
    expect(isValidGb28181Version('2016')).toBe(true);
    expect(isValidGb28181Version('2022')).toBe(true);
    expect(isValidGb28181Version('2023')).toBe(false);
    expect(isValidGb28181Version(null)).toBe(false);

    expect(isValidGb28181Charset('GB2312')).toBe(true);
    expect(isValidGb28181Charset('UTF-8')).toBe(true);
    expect(isValidGb28181Charset('UTF8')).toBe(false);
    expect(isValidGb28181Charset(undefined)).toBe(false);

    expect(isGb28181AccessProtocol('GB28181')).toBe(true);
    expect(isGb28181AccessProtocol('gb28181')).toBe(false);
    expect(isGb28181AccessProtocol('SIP')).toBe(false);
    expect(isGb28181AccessProtocol(undefined)).toBe(false);
  });
});
