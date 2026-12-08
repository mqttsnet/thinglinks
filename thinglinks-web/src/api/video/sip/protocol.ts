import { defHttp } from '/@/utils/http/axios';
import { RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';
import type { AxiosRequestConfig } from 'axios';

const MODULAR = 'protocolAccess';
const ServicePrefix = ServicePrefixEnum.VIDEO;

/** 监听端点。拉流型协议没有监听端口，该数组为空。 */
export interface ProtocolEndpoint {
  name: string;
  address?: string;
  port?: number;
  purpose: string;
}

export interface ProtocolCapabilities {
  realPlay: boolean;
  playback: boolean;
  ptz: boolean;
  broadcast: boolean;
}

/**
 * 接入协议在本平台实例上的状态。
 * 与设备维度的能力查询不同，这个回答的是「平台监听在哪、协议起没起来、设备怎么接」。
 */
export interface ProtocolAccessResultVO {
  protocol: string;
  protocolName: string;
  /** LISTEN 平台监听设备来连；PULL 平台主动去拉 */
  accessMode: 'LISTEN' | 'PULL';
  available: boolean;
  unavailableReason?: string;
  adapter?: string;
  endpoints: ProtocolEndpoint[];
  capabilities: ProtocolCapabilities;
  guidance: string;
  /** 媒体面由谁承载。说明码流实际经过哪一段，是判断部署拓扑与带宽落点的依据。 */
  mediaPath?: string;
  /** 核心接入步骤，按先后顺序。 */
  steps?: string[];
}

export const Api = {
  List: {
    url: `${ServicePrefix}/${MODULAR}/list`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
};

export const list = () => defHttp.request<ProtocolAccessResultVO[]>({ ...Api.List });
