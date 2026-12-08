import type { AxiosRequestConfig, AxiosResponse } from 'axios';
import { VAxios } from '/@/utils/http/axios/Axios';
import type { CreateAxiosOptions } from '/@/utils/http/axios/axiosTransform';

jest.mock('lodash-es', () => ({
  cloneDeep: (value: Record<string, unknown>) => {
    const cloned = jest.requireActual('lodash/cloneDeep')(value);
    // Mirrors the production lodash-es behavior for native AbortSignal host objects.
    if (value?.signal) cloned.signal = {};
    return cloned;
  },
}));

describe('VAxios AbortSignal transport boundary', () => {
  it('preserves the native signal identity through request config cloning', async () => {
    const client = new VAxios({
      transform: {},
      requestOptions: {},
    } as CreateAxiosOptions);
    const controller = new AbortController();
    let transported: AbortSignal | undefined;
    jest.spyOn(client.getAxios(), 'request').mockImplementation(async (config) => {
      transported = (config as AxiosRequestConfig).signal;
      return { data: { code: 0, data: true } } as AxiosResponse;
    });

    await client.request({
      url: '/video/broadcast/status',
      method: 'GET',
      signal: controller.signal,
    });

    expect(transported === controller.signal).toBe(true);
    expect(typeof transported?.addEventListener).toBe('function');
  });
});
