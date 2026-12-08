export type Gb28181Version = '2016' | '2022';

export type Gb28181Charset = 'GB2312' | 'UTF-8';

/**
 * GB28181 device-owned configuration stored under protocolConfig.gb28181.
 * Known backend fields are typed while the index signature keeps vendor/future keys round-trippable.
 */
export interface Gb28181DeviceConfig {
  [key: string]: unknown;
  gbVersion?: Gb28181Version | null;
  charset?: Gb28181Charset | null;
  geoCoordSys?: string | null;
  ssrcCheck?: boolean | null;
  subscribeCycleForCatalog?: boolean | null;
  subscribeCycleForMobilePosition?: boolean | null;
  subscribeCycleForAlarm?: boolean | null;
  mobilePositionSubmissionInterval?: number | null;
  positionCapability?: number | null;
  asMessageChannel?: boolean | null;
  broadcastPushAfterAck?: boolean | null;
  talkUsePs?: boolean | null;
}

export interface VideoDeviceStreamSourceConfig {
  [key: string]: unknown;
  url?: string | null;
  username?: string | null;
  streamPath?: string | null;
  rtpType?: string | null;
  // 留空表示这台设备不支持从设备起播；后端按 != null 判断，空串会真的清掉
  playbackUrlTemplate?: string | null;
  playbackTimeFormat?: string | null;
}

/**
 * Type-safe view of video_device.protocol_config. Top-level handler-owned fields remain optional;
 * device form submissions intentionally send only their owned nested protocol section.
 */
export interface VideoDeviceProtocolConfig {
  [key: string]: unknown;
  sipUserAgent?: string | null;
  sipContact?: string | null;
  catalogSyncTime?: string | null;
  deviceInfoSyncTime?: string | null;
  lastKeepaliveStatus?: string | null;
  lastKeepaliveErrorDetail?: string | null;
  lastKeepaliveErrorTime?: string | null;
  streamSource?: VideoDeviceStreamSourceConfig | null;
  gb28181?: Gb28181DeviceConfig | null;
}

export interface VideoDeviceInfoPageQuery {
  deviceIdentification?: string; // 设备唯一标识
  accessProtocol?: string; // 接入协议
  deviceName?: string; // 设备名称
  customName?: string; // 自定义别名
  manufacturer?: string; // 厂商
  model?: string; // 型号
  firmware?: string; // 固件版本
  host?: string; // 设备地址(IP/域名)
  port?: number; // 端口
  wanHost?: string; // 公网地址(IP/域名)
  lanHost?: string; // 局域网地址(IP/域名)
  accessEndpoint?: string; // 完整访问端点(host:port)
  sdpHost?: string; // 收流地址(IP/域名)
  localHost?: string; // 本地SIP交互地址(IP/域名)
  transport?: string; // 传输协议
  streamMode?: string; // 数据流传输模式
  onlineStatus?: boolean; // 在线状态
  registerTime?: string; // 注册时间
  lastKeepaliveTime?: string; // 最近心跳时间
  expires?: number; // 注册有效期
  keepaliveInterval?: number; // 心跳间隔
  keepaliveTimeoutCount?: number; // 心跳超时次数
  authType?: string; // 认证方式
  mediaIdentification?: string; // 关联流媒体标识
  channelCount?: number; // 通道数
  ability?: string; // 能力集
  extendParams?: string; // 扩展参数
  remark?: string; // 备注
  createdOrgId?: string; // 创建人组织
  createdTime?: string; // 创建时间
  id?: string; // 数据ID
}

export interface VideoDeviceInfoSaveVO {
  deviceIdentification?: string; // 设备唯一标识
  accessProtocol?: string; // 接入协议
  deviceName?: string; // 设备名称
  customName?: string; // 自定义别名
  manufacturer?: string; // 厂商
  model?: string; // 型号
  firmware?: string; // 固件版本
  host?: string; // 设备地址(IP/域名)
  port?: number; // 端口
  wanHost?: string; // 公网地址(IP/域名)
  lanHost?: string; // 局域网地址(IP/域名)
  accessEndpoint?: string; // 完整访问端点(host:port)
  sdpHost?: string; // 收流地址(IP/域名)
  localHost?: string; // 本地SIP交互地址(IP/域名)
  transport?: string; // 传输协议
  streamMode?: string; // 数据流传输模式
  onlineStatus?: boolean; // 在线状态
  registerTime?: string; // 注册时间
  lastKeepaliveTime?: string; // 最近心跳时间
  expires?: number; // 注册有效期
  keepaliveInterval?: number; // 心跳间隔
  keepaliveTimeoutCount?: number; // 心跳超时次数
  authType?: string; // 认证方式
  authSecret?: string; // 认证凭据
  mediaIdentification?: string; // 关联流媒体标识
  channelCount?: number; // 通道数
  ability?: string; // 能力集
  protocolConfig?: VideoDeviceProtocolConfig | null; // 协议专属配置(JSON)
  extendParams?: string; // 扩展参数
  remark?: string; // 备注
  createdOrgId?: string; // 创建人组织
}

export interface VideoDeviceInfoUpdateVO {
  id: string;
  deviceIdentification?: string; // 设备唯一标识
  accessProtocol?: string; // 接入协议
  deviceName?: string; // 设备名称
  customName?: string; // 自定义别名
  manufacturer?: string; // 厂商
  model?: string; // 型号
  firmware?: string; // 固件版本
  host?: string; // 设备地址(IP/域名)
  port?: number; // 端口
  wanHost?: string; // 公网地址(IP/域名)
  lanHost?: string; // 局域网地址(IP/域名)
  accessEndpoint?: string; // 完整访问端点(host:port)
  sdpHost?: string; // 收流地址(IP/域名)
  localHost?: string; // 本地SIP交互地址(IP/域名)
  transport?: string; // 传输协议
  streamMode?: string; // 数据流传输模式
  onlineStatus?: boolean; // 在线状态
  registerTime?: string; // 注册时间
  lastKeepaliveTime?: string; // 最近心跳时间
  expires?: number; // 注册有效期
  keepaliveInterval?: number; // 心跳间隔
  keepaliveTimeoutCount?: number; // 心跳超时次数
  authType?: string; // 认证方式
  authSecret?: string; // 认证凭据
  mediaIdentification?: string; // 关联流媒体标识
  channelCount?: number; // 通道数
  ability?: string; // 能力集
  protocolConfig?: VideoDeviceProtocolConfig | null; // 协议专属配置(JSON)
  extendParams?: string; // 扩展参数
  remark?: string; // 备注
  createdOrgId?: string; // 创建人组织
}

export interface VideoDeviceInfoResultVO {
  echoMap?: any;
  id?: string; // 唯一标识符
  createdTime?: string; // 创建时间
  createdBy?: string; // 创建人
  updatedTime?: string; // 最后修改时间
  updatedBy?: string; // 最后修改人
  deviceIdentification?: string; // 设备唯一标识
  accessProtocol?: string; // 接入协议
  deviceName?: string; // 设备名称
  customName?: string; // 自定义别名
  manufacturer?: string; // 厂商
  model?: string; // 型号
  firmware?: string; // 固件版本
  host?: string; // 设备地址(IP/域名)
  port?: number; // 端口
  wanHost?: string; // 公网地址(IP/域名)
  lanHost?: string; // 局域网地址(IP/域名)
  accessEndpoint?: string; // 完整访问端点(host:port)
  sdpHost?: string; // 收流地址(IP/域名)
  localHost?: string; // 本地SIP交互地址(IP/域名)
  transport?: string; // 传输协议
  streamMode?: string; // 数据流传输模式
  onlineStatus?: boolean; // 在线状态
  registerTime?: string; // 注册时间
  lastKeepaliveTime?: string; // 最近心跳时间
  expires?: number; // 注册有效期
  keepaliveInterval?: number; // 心跳间隔
  keepaliveTimeoutCount?: number; // 心跳超时次数
  authType?: string; // 认证方式
  authSecret?: string; // 认证凭据
  mediaIdentification?: string; // 关联流媒体标识
  channelCount?: number; // 通道数
  ability?: string; // 能力集
  protocolConfig?: VideoDeviceProtocolConfig | null; // 协议专属配置(JSON)
  extendParams?: string; // 扩展参数
  remark?: string; // 备注
  createdOrgId?: string; // 创建人组织
  deleted?: number; // 逻辑删除
}

/**
 * 设备接入协议能力。
 * 表示平台对该设备的接入协议实现到什么程度，不是设备硬件有没有这个能力。
 * 前端据此决定要不要给出对应入口——给出一个必然报错的按钮，比不给更糟。
 */
export interface DeviceCapabilityResultVO {
  deviceIdentification: string;
  accessProtocol: string;
  realPlay: boolean;
  playback: boolean;
  /** 能否检索设备端录像时段。能列出不等于能起播——ONVIF Profile G 就只能列。 */
  deviceRecordSearch: boolean;
  ptz: boolean;
  broadcast: boolean;
}
