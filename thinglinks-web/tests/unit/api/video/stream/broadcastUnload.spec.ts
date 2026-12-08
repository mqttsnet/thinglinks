import { broadcastStopOnUnload } from '/@/api/video/stream/broadcastUnload';

const fetchImpl = jest.fn(async () => ({ ok: true } as Response));

jest.mock('/@/utils/http/axios', () => ({
  defHttp: { request: jest.fn() },
}));

jest.mock('/@/hooks/setting', () => ({
  useGlobSetting: () => ({
    apiUrl: '/api/',
    urlPrefix: '',
    tokenKey: 'Token',
    tenantIdKey: 'TenantId',
    applicationIdKey: 'ApplicationId',
    authorizationKey: 'Authorization',
    multiTenantType: 'DATASOURCE_COLUMN',
    clientId: 'client',
    clientSecret: 'secret',
  }),
}));

jest.mock('/@/utils/auth', () => ({
  getToken: () => 'user-token',
  getTenantId: () => 'tenant-1',
  getApplicationId: () => 'application-1',
}));

describe('broadcastStopOnUnload', () => {
  beforeEach(() => fetchImpl.mockClear());

  it('uses the configured platform URL and auth/tenant headers with fetch keepalive', () => {
    broadcastStopOnUnload(
      {
        sessionId: 'session 1',
        deviceIdentification: 'device/1',
        channelIdentification: 'channel+1',
      },
      fetchImpl,
    );

    expect(fetchImpl).toHaveBeenCalledWith(
      '/api/video/broadcast/stop?sessionId=session+1&deviceIdentification=device%2F1&channelIdentification=channel%2B1',
      {
        method: 'DELETE',
        keepalive: true,
        credentials: 'include',
        referrerPolicy: 'no-referrer',
        headers: {
          Token: 'user-token',
          TenantId: 'tenant-1',
          ApplicationId: 'application-1',
          Authorization: 'Y2xpZW50OnNlY3JldA==',
          gray_version: 'mqttsnet',
        },
      },
    );
  });

  it('never throws when the unload transport rejects or throws synchronously', async () => {
    const rejectedFetch = jest.fn(() => Promise.reject(new Error('sensitive transport detail')));
    const throwingFetch = jest.fn(() => {
      throw new Error('sensitive transport detail');
    });

    expect(() =>
      broadcastStopOnUnload(
        {
          sessionId: 'session-1',
          deviceIdentification: 'device-1',
          channelIdentification: 'channel-1',
        },
        rejectedFetch as unknown as typeof fetch,
      ),
    ).not.toThrow();
    expect(() =>
      broadcastStopOnUnload(
        {
          sessionId: 'session-1',
          deviceIdentification: 'device-1',
          channelIdentification: 'channel-1',
        },
        throwingFetch as unknown as typeof fetch,
      ),
    ).not.toThrow();
    await Promise.resolve();
  });
});
