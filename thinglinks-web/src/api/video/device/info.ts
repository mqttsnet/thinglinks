import {
  VideoDeviceInfoSaveVO,
  VideoDeviceInfoUpdateVO,
  VideoDeviceInfoResultVO,
  VideoDeviceInfoPageQuery,
  DeviceCapabilityResultVO,
} from './model/infoModel';
import { PageParams, PageResult } from '/@/api/model/baseModel';
import { defHttp } from '/@/utils/http/axios';
import { RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';
import type { AxiosRequestConfig } from 'axios';

const MODULAR = 'videoDevice';
const ServicePrefix = ServicePrefixEnum.VIDEO;

export const Api = {
  /** 手动触发目录同步：向设备下发 Catalog 查询，把通道信息重新拉一遍 */
  SyncCatalog: {
    url: `${ServicePrefix}/${MODULAR}/syncCatalog`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
  Page: {
    url: `${ServicePrefix}/${MODULAR}/page`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
  Detail: {
    url: `${ServicePrefix}/${MODULAR}/detail`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
  /** 查询接入协议能力：平台对这台设备的协议实现到什么程度 */
  Capability: {
    url: `${ServicePrefix}/${MODULAR}/capability`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
  Copy: {
    url: `${ServicePrefix}/${MODULAR}/copy`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
  Save: {
    url: `${ServicePrefix}/${MODULAR}`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
  Update: {
    url: `${ServicePrefix}/${MODULAR}`,
    method: RequestEnum.PUT,
  },
  Delete: {
    url: `${ServicePrefix}/${MODULAR}`,
    method: RequestEnum.DELETE,
  } as AxiosRequestConfig,
  Query: {
    url: `${ServicePrefix}/${MODULAR}/query`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
};

export const copy = (id: string) =>
  defHttp.request<VideoDeviceInfoResultVO>({ ...Api.Copy, params: { id } });

export const page = (params: PageParams<VideoDeviceInfoPageQuery>) =>
  defHttp.request<PageResult<VideoDeviceInfoResultVO>>({ ...Api.Page, params });

export const detail = (id: string) =>
  defHttp.request<VideoDeviceInfoResultVO>({ ...Api.Detail, params: { id } });

export const capability = (deviceIdentification: string) =>
  defHttp.request<DeviceCapabilityResultVO>({
    ...Api.Capability,
    params: { deviceIdentification },
  });

export const query = (params: VideoDeviceInfoPageQuery) =>
  defHttp.request<VideoDeviceInfoResultVO[]>({ ...Api.Query, params });

export const save = (params: VideoDeviceInfoSaveVO) =>
  defHttp.request<VideoDeviceInfoResultVO>({ ...Api.Save, params });

export const update = (params: VideoDeviceInfoUpdateVO) =>
  defHttp.request<VideoDeviceInfoResultVO>({ ...Api.Update, params });

export const remove = (params: string[]) => defHttp.request<boolean>({ ...Api.Delete, params });

/**
 * 手动触发设备目录同步。
 *
 * <p>设备侧新增/移除通道、改了云台类型这类变化，平台不会主动感知——目录只在设备
 * 重新上线时才自动重查。缺了这个入口，用户唯一的办法是把设备断开等它超时离线，
 * 代价过高。
 *
 * @param deviceIdentification 设备国标编号；设备必须在线，否则后端拒绝
 */
export const syncCatalog = (deviceIdentification: string) =>
  defHttp.request<boolean>({
    ...Api.SyncCatalog,
    url: `${Api.SyncCatalog.url}?deviceIdentification=${encodeURIComponent(deviceIdentification)}`,
  });
