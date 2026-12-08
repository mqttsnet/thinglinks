import { defHttp } from '/@/utils/http/axios';
import { playbackSeek, recordQuery } from '/@/api/video/stream/playback';

jest.mock('/@/utils/http/axios', () => ({
  defHttp: { request: jest.fn() },
}));

const request = defHttp.request as jest.MockedFunction<typeof defHttp.request>;

describe('playback API', () => {
  beforeEach(() => request.mockReset());

  it('preserves recordQuery as a boolean command without fabricating a result list', async () => {
    request.mockResolvedValueOnce(true as never);
    const params = {
      deviceIdentification: 'device-1',
      channelIdentification: 'channel-1',
      startTime: '2026-08-30 00:00:00',
      endTime: '2026-08-30 23:59:59',
      type: 'all',
    };

    await expect(recordQuery(params)).resolves.toBe(true);
    expect(request).toHaveBeenCalledWith({
      url: '/video/playback/recordQuery',
      method: 'POST',
      params,
    });
  });

  it('sends seekTime as a relative-second query value', async () => {
    request.mockResolvedValueOnce(true as never);

    await playbackSeek('device 1', 'channel/1', 90);

    expect(request).toHaveBeenCalledWith({
      url: '/video/playback/seek?deviceIdentification=device%201&channelIdentification=channel%2F1&seekTime=90',
      method: 'POST',
    });
  });
});
