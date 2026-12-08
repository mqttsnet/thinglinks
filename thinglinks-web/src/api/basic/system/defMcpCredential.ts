import {
  DefMcpCredentialCreateResultVO,
  DefMcpCredentialDetailResultVO,
  DefMcpCredentialResultVO,
  DefMcpCredentialSaveVO,
  DefMcpCredentialUpdateVO,
  McpScopeOptionResultVO,
} from './model/defMcpCredentialModel';
import { defHttp } from '/@/utils/http/axios';
import { ContentTypeEnum, RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';
import type { AxiosRequestConfig } from 'axios';

const MODULAR = 'defMcpCredential';

export const Api = {
  List: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}/list`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
  Detail: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}/detail`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
  Create: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}`,
    method: RequestEnum.POST,
  } as AxiosRequestConfig,
  Update: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}`,
    method: RequestEnum.PUT,
  } as AxiosRequestConfig,
  UpdateStatus: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}/status`,
    method: RequestEnum.PUT,
  } as AxiosRequestConfig,
  Delete: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}`,
    method: RequestEnum.DELETE,
  } as AxiosRequestConfig,
  Scopes: {
    url: `${ServicePrefixEnum.SYSTEM}/${MODULAR}/scopes`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
};

export const list = () => defHttp.request<DefMcpCredentialResultVO[]>({ ...Api.List });

/**
 * 明文凭证只在本接口下发，列表不返回
 */
export const detail = (id: string) =>
  defHttp.request<DefMcpCredentialDetailResultVO>({ ...Api.Detail, params: { id } });

export const create = (params: DefMcpCredentialSaveVO) =>
  defHttp.request<DefMcpCredentialCreateResultVO>({ ...Api.Create, params });

export const update = (params: DefMcpCredentialUpdateVO) =>
  defHttp.request<boolean>({ ...Api.Update, params });

export const updateStatus = (id: string, status: boolean) =>
  defHttp.request<boolean>({
    ...Api.UpdateStatus,
    params: { id, status },
    headers: {
      'Content-Type': ContentTypeEnum.FORM_URLENCODED,
    },
  });

/**
 * 可勾选的作用域清单。由服务端下发，不在前端维护——
 * 两边各写一份的话，后端加了新能力域而前端没跟上，用户永远勾不到它
 */
export const scopes = () => defHttp.request<McpScopeOptionResultVO[]>({ ...Api.Scopes });

export const remove = (id: string) =>
  defHttp.request<boolean>({
    ...Api.Delete,
    params: { id },
    headers: {
      'Content-Type': ContentTypeEnum.FORM_URLENCODED,
    },
  });
