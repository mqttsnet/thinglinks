import { defHttp } from '/@/utils/http/axios';
import {
  BroadcastApiError,
  broadcastStart,
  broadcastStatus,
  broadcastStop,
  normalizeBroadcastCode,
  normalizeBroadcastFailure,
} from '/@/api/video/stream/broadcast';

jest.mock('/@/utils/http/axios', () => ({
  defHttp: { request: jest.fn() },
}));

const request = defHttp.request as jest.MockedFunction<typeof defHttp.request>;

describe('broadcast API', () => {
  beforeEach(() => request.mockReset());

  it('uses exact body/query contracts and disables default response transformation', async () => {
    const controller = new AbortController();
    request
      .mockResolvedValueOnce({ code: 0, data: { sessionId: 's-1' } } as never)
      .mockResolvedValueOnce({ code: 0, data: { sessionId: 's-1', status: 'Starting' } } as never)
      .mockResolvedValueOnce({ code: 0, data: true } as never);

    await broadcastStart({ deviceIdentification: 'd 1', channelIdentification: 'c/1' });
    await broadcastStatus('s-1', controller.signal);
    await broadcastStop(
      {
        sessionId: 's-1',
        deviceIdentification: 'd 1',
        channelIdentification: 'c/1',
      },
      controller.signal,
    );

    expect(request.mock.calls[0]).toEqual([
      expect.objectContaining({
        url: '/video/broadcast/start',
        method: 'POST',
        data: { deviceIdentification: 'd 1', channelIdentification: 'c/1' },
      }),
      { isTransformResponse: false, errorMessageMode: 'none' },
    ]);
    expect(request.mock.calls[1][0]).toEqual(
      expect.objectContaining({
        url: '/video/broadcast/status',
        params: { sessionId: 's-1' },
        signal: controller.signal,
      }),
    );
    expect(request.mock.calls[2][0].signal).toBe(controller.signal);
    expect(request.mock.calls[2][0].url).toBe(
      '/video/broadcast/stop?sessionId=s-1&deviceIdentification=d+1&channelIdentification=c%2F1',
    );
  });

  it('keeps business codes without localized messages', async () => {
    request.mockResolvedValue({ code: 109002005, msg: 'token=secret', data: null } as never);

    await expect(
      broadcastStart({ deviceIdentification: 'd', channelIdentification: 'c' }),
    ).rejects.toMatchObject({ name: 'BroadcastApiError', kind: 'business', code: '109002005' });

    try {
      await broadcastStart({ deviceIdentification: 'd', channelIdentification: 'c' });
    } catch (error) {
      expect(String((error as Error).message)).not.toContain('secret');
    }
  });

  it.each([
    ['109_001_001', '109001001'],
    [109002006, '109002006'],
    [-9, '-9'],
    ['bad', undefined],
  ])('normalizes code %p', (input, expected) => {
    expect(normalizeBroadcastCode(input)).toBe(expected);
  });

  it('normalizes HTTP, timeout, network, wrapped and unknown failures', async () => {
    const http = {
      isAxiosError: true,
      response: { status: 400, data: { code: 109002006 } },
    };
    const timeout = { isAxiosError: true, code: 'ECONNABORTED' };
    const network = { isAxiosError: true, code: 'ERR_NETWORK' };
    const wrapped = Promise.reject(http);
    void wrapped.catch(() => undefined);

    await expect(normalizeBroadcastFailure(http)).resolves.toMatchObject({
      kind: 'http',
      code: '109002006',
    });
    await expect(normalizeBroadcastFailure(timeout)).resolves.toMatchObject({ kind: 'timeout' });
    await expect(normalizeBroadcastFailure(network)).resolves.toMatchObject({ kind: 'network' });
    await expect(normalizeBroadcastFailure(wrapped)).resolves.toMatchObject({
      kind: 'http',
      code: '109002006',
    });
    await expect(normalizeBroadcastFailure(new Error('publishToken=secret'))).resolves.toEqual(
      new BroadcastApiError('unknown'),
    );
  });
});
