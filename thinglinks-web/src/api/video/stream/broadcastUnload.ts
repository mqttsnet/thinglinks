import { Base64 } from 'js-base64';
import { MultiTenantTypeEnum } from '/@/enums/biz/tenant';
import { useGlobSetting } from '/@/hooks/setting';
import { getApplicationId, getTenantId, getToken } from '/@/utils/auth';
import type { BroadcastStopParams } from './model/broadcastModel';
import { Api } from './broadcast';

function appendUrlPath(base: string, path: string): string {
  const normalizedBase = base.trim().replace(/\/+$/, '');
  const normalizedPath = path.trim().replace(/^\/+/, '');
  if (!normalizedBase) return `/${normalizedPath}`;
  if (!normalizedPath) return normalizedBase;
  return `${normalizedBase}/${normalizedPath}`;
}

function addHeader(headers: Record<string, string>, name: string, value: string): void {
  if (name.trim() && value) headers[name] = value;
}

/**
 * Starts a credentialed keepalive DELETE during page unload. It mirrors the platform Axios URL and
 * identity headers but never returns, stores or logs their values. The normal bounded Axios stop in
 * useTalk remains authoritative because browsers may still discard keepalive work while exiting.
 */
export function broadcastStopOnUnload(params: BroadcastStopParams, fetchImpl?: typeof fetch): void {
  try {
    const transport = fetchImpl || (typeof fetch === 'undefined' ? undefined : fetch);
    if (!transport) return;
    const globSetting = useGlobSetting();
    const apiBase = appendUrlPath(globSetting.apiUrl || '', globSetting.urlPrefix || '');
    const stopUrl = appendUrlPath(apiBase, Api.Stop.url);
    const query = new URLSearchParams({
      sessionId: params.sessionId,
      deviceIdentification: params.deviceIdentification,
      channelIdentification: params.channelIdentification,
    });
    const headers: Record<string, string> = {};
    const token = getToken();
    addHeader(headers, globSetting.tokenKey, typeof token === 'string' ? token : '');
    if (globSetting.multiTenantType !== MultiTenantTypeEnum.NONE) {
      addHeader(headers, globSetting.tenantIdKey, getTenantId());
    }
    addHeader(headers, globSetting.applicationIdKey, getApplicationId());
    addHeader(
      headers,
      globSetting.authorizationKey,
      Base64.encode(`${globSetting.clientId}:${globSetting.clientSecret}`),
    );
    headers.gray_version = 'mqttsnet';

    void transport(`${stopUrl}?${query.toString()}`, {
      method: 'DELETE',
      keepalive: true,
      credentials: 'include',
      referrerPolicy: 'no-referrer',
      headers,
    }).catch(() => undefined);
  } catch (_error) {
    // Best effort only. The ordinary authenticated stop was already started by useTalk.
  }
}
