import {
  SopDocAppSaveVO,
  SopDocAppUpdateVO,
  SopDocAppResultVO,
  SopDocAppPageQuery,
  SopDocAppTokenVO,
} from './model/sopDocAppModel';
import { PageParams, PageResult } from '/@/api/model/baseModel';
import { defHttp } from '/@/utils/http/axios';
import { RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';
import type { AxiosRequestConfig } from 'axios';

const MODULAR = 'sopDocApp';
const ServicePrefix = ServicePrefixEnum.SOPADMIN;

export const Api = {
  Page: {
    url: `${ServicePrefix}/${MODULAR}/page`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
  Detail: {
    url: `${ServicePrefix}/${MODULAR}/detail`,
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
  ChangeToken: {
    url: `${ServicePrefix}/${MODULAR}/changeToken`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
};

export const copy = (id: string) =>
  defHttp.request<SopDocAppResultVO>({ ...Api.Copy, params: { id } });

export const page = (params: PageParams<SopDocAppPageQuery>) =>
  defHttp.request<PageResult<SopDocAppResultVO>>({ ...Api.Page, params });

export const detail = (id: string) =>
  defHttp.request<SopDocAppResultVO>({ ...Api.Detail, params: { id } });

export const query = (params: SopDocAppPageQuery) =>
  defHttp.request<SopDocAppResultVO[]>({ ...Api.Query, params });

export const save = (params: SopDocAppSaveVO) =>
  defHttp.request<SopDocAppResultVO>({ ...Api.Save, params });

export const update = (params: SopDocAppUpdateVO) =>
  defHttp.request<SopDocAppResultVO>({ ...Api.Update, params });

export const remove = (params: string[]) => defHttp.request<boolean>({ ...Api.Delete, params });

// 修改应用绑定的 Torna token：后端会清空原有文档，按新 token 回填应用名称并重新同步
export const changeToken = (params: SopDocAppTokenVO) =>
  defHttp.request<SopDocAppResultVO>({ ...Api.ChangeToken, params });
