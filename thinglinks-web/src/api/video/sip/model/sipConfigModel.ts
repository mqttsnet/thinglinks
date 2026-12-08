export interface VideoSipConfigResultVO {
  echoMap?: any;
  id?: string;
  configName?: string;
  sipId?: string;
  sipDomain?: string;
  sipPassword?: string;
  isDefault?: number;
  registerInterval?: number;
  status?: number;
  ipWhitelist?: string;
  allowDeviceAutoRegister?: number;
  autoRegisterChannelLimit?: number;
  remark?: string;
  createdOrgId?: string;
  createdTime?: string;
  createdBy?: string;
  updatedTime?: string;
}

export interface VideoSipConfigSaveVO {
  configName: string;
  sipId: string;
  sipDomain: string;
  sipPassword?: string;
  isDefault?: number;
  registerInterval?: number;
  status?: number;
  ipWhitelist?: string;
  allowDeviceAutoRegister?: number;
  autoRegisterChannelLimit?: number;
  remark?: string;
}

export interface VideoSipConfigPageQuery {
  configName?: string;
  sipId?: string;
  sipDomain?: string;
  status?: number;
}

/**
 * 集群内一个 SIP 服务实例。
 *
 * <p>由各实例心跳注册到 Redis，`registerTime` 超过两个心跳周期未续期时后端会把
 * `onlineStatus` 置 false，节点仍留在列表里以便运维看出「它挂了」而不是「它不存在」。</p>
 */
export interface SipServerNode {
  /** 集群内唯一，形如 `主机名@网卡IP:端口`。容器下主机名即容器 ID */
  instanceId: string;
  /**
   * 该实例扫描到的监听网卡。
   *
   * <p><b>这是诊断信息，不是摄像头该连的地址。</b>容器部署下这里是容器内网地址，
   * 摄像头该填的是下面的 `publicHost` / `publicPort`。</p>
   */
  monitorIps?: string[];
  /** 容器内监听端口，同样是诊断信息 */
  port?: number;
  /**
   * 该实例的对外可达地址——**摄像头「SIP 服务器地址」填这个**。
   *
   * <p>由运维在部署编排里按实例注入（`SIP_PUBLIC_HOST`）。未配置时后端回落到
   * 扫描到的网卡地址，那只适合本地开发。</p>
   */
  publicHost?: string;
  /**
   * 该实例的对外可达端口——**摄像头「SIP 服务器端口」填这个**。
   *
   * <p>做了宿主机端口映射时与 `port` 不同（例如宿主 15060 → 容器 5060）。
   * 同一宿主部署多个实例正是靠它区分。</p>
   */
  publicPort?: number;
  onlineStatus?: boolean;
  /** 最后一次心跳续期时间 */
  registerTime?: string;
}

export interface SipServerInfo {
  /**
   * 全集群一致的容器内监听端口。
   *
   * <p><b>不是设备要填的端口。</b>做了端口映射时，设备填的是各节点的 `publicPort`。</p>
   */
  port?: number;
  /** 全集群一致的指令超时 */
  timeout?: number;
  /** 当前在线的节点。心跳过期的实例不返回 */
  nodes?: SipServerNode[];
  nodeCount?: number;
  /**
   * @deprecated 只代表恰好处理本次请求的那个实例，集群下不是全貌。请改用 `nodes`。
   * 保留仅为兼容尚未升级的调用方。
   */
  monitorIps?: string[];
}
