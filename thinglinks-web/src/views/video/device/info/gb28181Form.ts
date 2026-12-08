import type {
  Gb28181Charset,
  Gb28181DeviceConfig,
  Gb28181Version,
  VideoDeviceProtocolConfig,
} from '/@/api/video/device/model/infoModel';

export interface Gb28181FormValues {
  gbVersion: Gb28181Version;
  gbCharset: Gb28181Charset;
  subscribeCycleForCatalog: boolean;
  subscribeCycleForAlarm: boolean;
  subscribeCycleForMobilePosition: boolean;
  broadcastPushAfterAck: boolean;
  talkUsePs: boolean;
}

export interface Gb28181FormState {
  rawGb28181: Gb28181DeviceConfig;
  values: Gb28181FormValues;
}

export interface Gb28181ProtocolPatch {
  gb28181: Gb28181DeviceConfig;
}

export const GB28181_FORM_DEFAULTS: Readonly<Gb28181FormValues> = Object.freeze({
  gbVersion: '2016',
  gbCharset: 'GB2312',
  subscribeCycleForCatalog: false,
  subscribeCycleForAlarm: false,
  subscribeCycleForMobilePosition: false,
  broadcastPushAfterAck: false,
  talkUsePs: true,
});

const GB28181_VERSION_VALUES: ReadonlyArray<Gb28181Version> = ['2016', '2022'];
const GB28181_CHARSET_VALUES: ReadonlyArray<Gb28181Charset> = ['GB2312', 'UTF-8'];
const ACTIVE_STREAM_PROTOCOLS = ['RTSP', 'ONVIF'];

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

/** Deep-clone the JSON-shaped protocol node without cloning the handler-owned parent object. */
function deepCloneProtocolValue<T>(value: T): T {
  if (Array.isArray(value)) {
    return value.map((item) => deepCloneProtocolValue(item)) as T;
  }
  if (isRecord(value)) {
    return Object.fromEntries(
      Object.entries(value).map(([key, item]) => [key, deepCloneProtocolValue(item)]),
    ) as T;
  }
  return value;
}

export function isGb28181AccessProtocol(value: unknown): value is 'GB28181' {
  return value === 'GB28181';
}

export function isValidGb28181Version(value: unknown): value is Gb28181Version {
  return GB28181_VERSION_VALUES.includes(value as Gb28181Version);
}

export function isValidGb28181Charset(value: unknown): value is Gb28181Charset {
  return GB28181_CHARSET_VALUES.includes(value as Gb28181Charset);
}

export function createGb28181FormState(
  protocolConfig?: VideoDeviceProtocolConfig | null,
): Gb28181FormState {
  const incomingGb28181 = isRecord(protocolConfig?.gb28181)
    ? (protocolConfig?.gb28181 as Gb28181DeviceConfig)
    : {};
  const rawGb28181 = deepCloneProtocolValue(incomingGb28181);

  return {
    rawGb28181,
    values: {
      gbVersion: rawGb28181.gbVersion ?? GB28181_FORM_DEFAULTS.gbVersion,
      gbCharset: rawGb28181.charset ?? GB28181_FORM_DEFAULTS.gbCharset,
      subscribeCycleForCatalog:
        rawGb28181.subscribeCycleForCatalog ?? GB28181_FORM_DEFAULTS.subscribeCycleForCatalog,
      subscribeCycleForAlarm:
        rawGb28181.subscribeCycleForAlarm ?? GB28181_FORM_DEFAULTS.subscribeCycleForAlarm,
      subscribeCycleForMobilePosition:
        rawGb28181.subscribeCycleForMobilePosition ??
        GB28181_FORM_DEFAULTS.subscribeCycleForMobilePosition,
      broadcastPushAfterAck:
        rawGb28181.broadcastPushAfterAck ?? GB28181_FORM_DEFAULTS.broadcastPushAfterAck,
      talkUsePs: rawGb28181.talkUsePs ?? GB28181_FORM_DEFAULTS.talkUsePs,
    },
  };
}

export function buildGb28181ProtocolPatch(
  rawGb28181: Gb28181DeviceConfig,
  values: Gb28181FormValues,
): Gb28181ProtocolPatch {
  return {
    gb28181: {
      ...deepCloneProtocolValue(rawGb28181),
      gbVersion: values.gbVersion,
      charset: values.gbCharset,
      subscribeCycleForCatalog: values.subscribeCycleForCatalog,
      subscribeCycleForAlarm: values.subscribeCycleForAlarm,
      subscribeCycleForMobilePosition: values.subscribeCycleForMobilePosition,
      broadcastPushAfterAck: values.broadcastPushAfterAck,
      talkUsePs: values.talkUsePs,
    },
  };
}

function deleteFlatProtocolFields(out: Record<string, unknown>): void {
  delete out.streamSourceUrl;
  delete out.streamSourceUsername;
  delete out.streamSourcePath;
  delete out.streamSourceRtpType;
  delete out.streamSourcePlaybackTemplate;
  delete out.streamSourcePlaybackTimeFormat;
  delete out.gbVersion;
  delete out.gbCharset;
  delete out.subscribeCycleForCatalog;
  delete out.subscribeCycleForAlarm;
  delete out.subscribeCycleForMobilePosition;
  delete out.broadcastPushAfterAck;
  delete out.talkUsePs;
}

/**
 * Convert the two protocol-owned flat form sections into their wire shape.
 * RTSP/ONVIF keeps its existing packing behavior; GB28181 deliberately replaces any stale
 * top-level protocolConfig with the single UI-owned gb28181 node.
 */
export function packDeviceProtocolConfig<T extends Record<string, unknown>>(
  params: T,
  rawGb28181: Gb28181DeviceConfig,
): T & { protocolConfig?: VideoDeviceProtocolConfig } {
  const out: Record<string, unknown> = { ...params };
  const accessProtocol = params.accessProtocol;
  const normalizedProtocol = String(accessProtocol || '').toUpperCase();

  if (ACTIVE_STREAM_PROTOCOLS.includes(normalizedProtocol)) {
    const streamSource: Record<string, unknown> = {};
    if (params.streamSourceUrl) streamSource.url = params.streamSourceUrl;
    if (params.streamSourceUsername) streamSource.username = params.streamSourceUsername;
    if (params.streamSourcePath) streamSource.streamPath = params.streamSourcePath;
    if (params.streamSourceRtpType) streamSource.rtpType = params.streamSourceRtpType;
    if (normalizedProtocol === 'RTSP') {
      // 这两项无条件带上、空串也发：留空是「这台设备不支持从设备起播」的正常操作。
      // 若沿用上面「有值才发」的写法，后端收不到字段就当作不改动，
      // 用户配过一次模板就再也关不掉，回放入口会永远亮着。
      streamSource.playbackUrlTemplate = String(params.streamSourcePlaybackTemplate ?? '').trim();
      streamSource.playbackTimeFormat = String(params.streamSourcePlaybackTimeFormat ?? '').trim();
    }
    out.protocolConfig = {
      ...(isRecord(params.protocolConfig) ? params.protocolConfig : {}),
      streamSource,
    };
  } else if (isGb28181AccessProtocol(accessProtocol)) {
    out.protocolConfig = buildGb28181ProtocolPatch(rawGb28181, {
      gbVersion: params.gbVersion as Gb28181Version,
      gbCharset: params.gbCharset as Gb28181Charset,
      subscribeCycleForCatalog: params.subscribeCycleForCatalog as boolean,
      subscribeCycleForAlarm: params.subscribeCycleForAlarm as boolean,
      subscribeCycleForMobilePosition: params.subscribeCycleForMobilePosition as boolean,
      broadcastPushAfterAck: params.broadcastPushAfterAck as boolean,
      talkUsePs: params.talkUsePs as boolean,
    });
  }

  deleteFlatProtocolFields(out);
  return out as T & { protocolConfig?: VideoDeviceProtocolConfig };
}
