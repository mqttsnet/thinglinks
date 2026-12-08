import axios, { type AxiosRequestConfig } from 'axios';
import { defHttp } from '/@/utils/http/axios';
import { RequestEnum } from '/@/enums/httpEnum';
import { ServicePrefixEnum } from '/@/enums/commonEnum';
import type {
  BroadcastEnvelope,
  BroadcastStartParams,
  BroadcastStartResult,
  BroadcastStatusResult,
  BroadcastStopParams,
} from './model/broadcastModel';

const MODULAR = 'broadcast';
const ServicePrefix = ServicePrefixEnum.VIDEO;

export type BroadcastApiErrorKind = 'business' | 'http' | 'timeout' | 'network' | 'unknown';

export class BroadcastApiError extends Error {
  readonly code?: string;
  readonly kind: BroadcastApiErrorKind;

  constructor(kind: BroadcastApiErrorKind, code?: string) {
    super('Broadcast request failed');
    this.name = 'BroadcastApiError';
    this.kind = kind;
    this.code = normalizeBroadcastCode(code);
  }
}

export const Api = {
  Start: { url: `${ServicePrefix}/${MODULAR}/start`, method: RequestEnum.POST },
  Status: { url: `${ServicePrefix}/${MODULAR}/status`, method: RequestEnum.GET },
  Stop: { url: `${ServicePrefix}/${MODULAR}/stop`, method: RequestEnum.DELETE },
} as const;

export function normalizeBroadcastCode(value: unknown): string | undefined {
  if (value === null || value === undefined) return undefined;
  const normalized = String(value).trim().replace(/_/g, '');
  return /^-?\d+$/.test(normalized) ? normalized : undefined;
}

function extractEnvelope(value: unknown): BroadcastEnvelope<unknown> | undefined {
  if (!value || typeof value !== 'object' || !Reflect.has(value, 'code')) return undefined;
  return value as BroadcastEnvelope<unknown>;
}

export function normalizeBroadcastError(error: unknown): BroadcastApiError {
  if (error instanceof BroadcastApiError) return error;
  if (axios.isAxiosError(error)) {
    const envelope = extractEnvelope(error.response?.data);
    const code = normalizeBroadcastCode(envelope?.code);
    if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') {
      return new BroadcastApiError('timeout', code);
    }
    if (!error.response) return new BroadcastApiError('network', code);
    return new BroadcastApiError('http', code);
  }
  return new BroadcastApiError('unknown');
}

async function unwrapRejectedReason(error: unknown): Promise<unknown> {
  let current = error;
  for (let depth = 0; depth < 3; depth += 1) {
    if (!current || typeof (current as PromiseLike<unknown>).then !== 'function') break;
    try {
      current = await (current as PromiseLike<unknown>);
    } catch (nested) {
      current = nested;
    }
  }
  return current;
}

export async function normalizeBroadcastFailure(error: unknown): Promise<BroadcastApiError> {
  return normalizeBroadcastError(await unwrapRejectedReason(error));
}

async function requestBroadcast<T>(config: AxiosRequestConfig): Promise<T> {
  try {
    const envelope = await defHttp.request<BroadcastEnvelope<T>>(config, {
      isTransformResponse: false,
      errorMessageMode: 'none',
    });
    const code = normalizeBroadcastCode(envelope?.code);
    if (code !== '0') throw new BroadcastApiError('business', code);
    return envelope.data;
  } catch (error) {
    throw await normalizeBroadcastFailure(error);
  }
}

export function broadcastStart(data: BroadcastStartParams) {
  return requestBroadcast<BroadcastStartResult>({ ...Api.Start, data });
}

export function broadcastStatus(sessionId: string, signal?: AbortSignal) {
  return requestBroadcast<BroadcastStatusResult>({
    ...Api.Status,
    params: { sessionId },
    signal,
  });
}

export function broadcastStop(params: BroadcastStopParams, signal?: AbortSignal) {
  const query = new URLSearchParams({
    sessionId: params.sessionId,
    deviceIdentification: params.deviceIdentification,
    channelIdentification: params.channelIdentification,
  });
  return requestBroadcast<boolean>({
    ...Api.Stop,
    url: `${Api.Stop.url}?${query.toString()}`,
    signal,
  });
}
