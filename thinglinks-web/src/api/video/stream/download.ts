import type { DownloadStartParams, DownloadResultVO } from './model/downloadModel';
import { defHttp } from '/@/utils/http/axios';
import { RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';

const MODULAR = 'download';
const ServicePrefix = ServicePrefixEnum.VIDEO;

const buildQuery = (params: Record<string, any>) =>
  Object.entries(params)
    .filter(([, v]) => v !== undefined && v !== null)
    .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
    .join('&');

/**
 * 发起倍速回看，返回多协议流地址，形状与回放一致。
 *
 * 这里显式用 data 而不是像 playback.ts 那样用 params：后端是 @RequestBody，
 * params 之所以也能通，是靠 axios 拦截器「非 GET 请求没提供 data 就把 params 当 data」
 * 那条隐式转换。写成 data 意图更清楚。
 */
export const downloadStart = (params: DownloadStartParams) =>
  defHttp.request<DownloadResultVO>({
    url: `${ServicePrefix}/${MODULAR}/start`,
    method: RequestEnum.POST,
    data: params,
  });

/** 停止倍速回看。与回放的 stop 一样走 DELETE 加查询参数 */
export const downloadStop = (deviceIdentification: string, channelIdentification: string) =>
  defHttp.request<boolean>({
    url: `${ServicePrefix}/${MODULAR}/stop?${buildQuery({ deviceIdentification, channelIdentification })}`,
    method: RequestEnum.DELETE,
  });
