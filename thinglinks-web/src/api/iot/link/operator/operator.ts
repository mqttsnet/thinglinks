import { defHttp } from '/@/utils/http/axios';
import { RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';
import { useI18n } from '/@/hooks/web/useI18n';
import type { AxiosRequestConfig } from 'axios';

const MODULAR = 'ruleCondition/operator';
const ServicePrefix = ServicePrefixEnum.RULE;

export const Api = {
  OperateList: {
    url: `${ServicePrefix}/${MODULAR}/operateList`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
  ConnectList: {
    url: `${ServicePrefix}/${MODULAR}/connectList`,
    method: RequestEnum.GET,
  } as AxiosRequestConfig,
};

export interface ConditionOperator {
  name: string;
  value: string;
  desc: string;
  supportedDataTypes: string[] | null;
}

/** 后端返回的名称只有中文，按运算符编码换成当前语言，没有对应文案时保留原文 */
export function operatorLabel(name?: string, fallback = ''): string {
  const { t } = useI18n();
  const key = `iot.link.engine.operator.${name}`;
  const label = name ? t(key) : '';
  return label && label !== key ? label : fallback;
}

const localize = (list: ConditionOperator[]) =>
  (list || []).map((item) => ({ ...item, desc: operatorLabel(item.name, item.desc) }));

export const operate = async (params: {}) =>
  localize(await defHttp.request<ConditionOperator[]>({ ...Api.OperateList, params }));
export const connect = async (params: {}) =>
  localize(await defHttp.request<ConditionOperator[]>({ ...Api.ConnectList, params }));
