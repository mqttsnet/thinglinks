package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlayService;
import com.mqttsnet.thinglinks.video.service.stream.RtspSourceUrlBuilder;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 拉流代理注册失败时的在线状态回写。
 *
 * <p>这是主动拉流设备「离线」这一侧的来源之一。删掉这次置离线，功能上不会报任何错——
 * 拉流该失败还是失败——但设备会从此一直显示在线。
 */
class RtspProxyFailureLivenessTest {

    private static final String DEVICE = "RTSP_VERIFY_001";
    private static final String MEDIA_ID = "zlm-a@1";
    private static final String RTSP_URL = "rtsp://127.0.0.1:554/live";
    private static final String SESSION = InviteSessionTypeEnum.PLAY.getValue();

    private final VideoDeviceService deviceService = mock(VideoDeviceService.class);
    private final VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
    private final ZlmMediaServerOpenAnyTenantService zlm = mock(ZlmMediaServerOpenAnyTenantService.class);
    private final StreamInfoService streamInfoService = mock(StreamInfoService.class);
    private final RtspSourceUrlBuilder rtspSourceUrlBuilder = mock(RtspSourceUrlBuilder.class);

    private final RtspPlayService rtspPlayService =
            new RtspPlayService(deviceService, mediaServerService, zlm, streamInfoService,
                    rtspSourceUrlBuilder);

    /** ZLM 拉不动这路流：设备当场没应答，这是「不可用」的硬证据，必须落一次离线。 */
    @Test
    void proxyRegistrationFailureMarksDeviceOffline() {
        givenDeviceAndMediaServer();
        when(zlm.addStreamProxy(any(), anyString(), anyString(), anyString(), any(), any(), anyString()))
                .thenReturn(null);

        assertThrows(BizException.class,
                () -> rtspPlayService.proxyUrl(DEVICE, null, RTSP_URL, SESSION));

        verify(deviceService, times(1))
                .updateDeviceLiveness(eq(DEVICE), eq(null), eq(Boolean.FALSE), anyLong());
    }

    /** 空串与 null 是同一种失败，不能只挡住其中一种。 */
    @Test
    void blankStreamKeyIsAlsoAFailure() {
        givenDeviceAndMediaServer();
        when(zlm.addStreamProxy(any(), anyString(), anyString(), anyString(), any(), any(), anyString()))
                .thenReturn("");

        assertThrows(BizException.class,
                () -> rtspPlayService.proxyUrl(DEVICE, null, RTSP_URL, SESSION));

        verify(deviceService).updateDeviceLiveness(eq(DEVICE), eq(null), eq(Boolean.FALSE), anyLong());
    }

    /**
     * 注册成功**不**写在线。
     * <p>addStreamProxy 成功只说明 ZLM 接下了这个请求，不代表摄像机真的出流了。
     * 在这里写在线，等于把「平台发得出请求」当成「设备活着」，又绕回老问题。
     * 在线由流真正到达节点的回调来落。
     */
    @Test
    void successfulProxyDoesNotWriteOnline() {
        givenDeviceAndMediaServer();
        when(zlm.addStreamProxy(any(), anyString(), anyString(), anyString(), any(), any(), anyString()))
                .thenReturn("proxy-key");
        when(streamInfoService.buildAndCacheStreamInfo(any(), anyString(), anyString(),
                anyString(), anyString(), anyString(), any())).thenReturn(new StreamInfo());

        rtspPlayService.proxyUrl(DEVICE, null, RTSP_URL, SESSION);

        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 置离线是旁路动作，它自己失败不能盖掉「拉流失败」这个要报给调用方的结果。 */
    @Test
    void offlineWriteFailureDoesNotMaskThePullFailure() {
        givenDeviceAndMediaServer();
        when(zlm.addStreamProxy(any(), anyString(), anyString(), anyString(), any(), any(), anyString()))
                .thenReturn(null);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong()))
                .thenThrow(new RuntimeException("cache down"));

        BizException thrown = assertThrows(BizException.class,
                () -> rtspPlayService.proxyUrl(DEVICE, null, RTSP_URL, SESSION));

        assertTrue(String.valueOf(thrown.getMessage()).contains("注册 RTSP 拉流失败"),
                "调用方要看到的是拉流失败，不是置离线时的缓存异常");
    }

    private void givenDeviceAndMediaServer() {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE);
        device.setMediaIdentification(MEDIA_ID);
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device);

        VideoMediaServerResultDTO mediaServer = new VideoMediaServerResultDTO();
        mediaServer.setMediaIdentification(MEDIA_ID);
        when(mediaServerService.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(mediaServer);

        // 流还没起，才会走到 addStreamProxy
        when(zlm.isStreamReady(any(), anyString(), anyString())).thenReturn(false);
    }
}
