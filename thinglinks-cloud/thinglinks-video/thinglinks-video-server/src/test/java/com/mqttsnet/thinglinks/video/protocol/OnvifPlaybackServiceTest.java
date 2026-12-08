package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver;
import com.mqttsnet.thinglinks.video.onvif.OnvifPlaybackService;
import com.mqttsnet.thinglinks.video.onvif.OnvifRecordingSearchService;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlayService;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * <p>
 * ONVIF 设备侧回放的行为约束。
 * 这条链路曾被判定为「做不到」，理由是 addStreamProxy 带不了 RTSP Range 头；
 * 实际 Profile G 把时间选择放在 GetReplayUri 返回的地址上，只要一个 URL 就够。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@DisplayName("ONVIF 设备侧回放")
class OnvifPlaybackServiceTest {

    private static final String DEVICE = "ONVIF_192.0.2.64_80";
    private static final String CHANNEL = "ONVIF_192.0.2.64_80";
    private static final String REPLAY_URL = "http://192.0.2.64/onvif/replay_service";

    private OnvifSoapClient soapClient;
    private OnvifEndpointResolver resolver;
    private OnvifRecordingSearchService searchService;
    private RtspPlayService rtspPlayService;
    private OnvifPlaybackService service;

    private LocalDateTime start;
    private LocalDateTime end;

    @BeforeEach
    void setUp() {
        soapClient = mock(OnvifSoapClient.class);
        resolver = mock(OnvifEndpointResolver.class);
        searchService = mock(OnvifRecordingSearchService.class);
        rtspPlayService = mock(RtspPlayService.class);
        service = new OnvifPlaybackService(soapClient, resolver, searchService, rtspPlayService);
        start = LocalDateTime.of(2026, 9, 8, 8, 0);
        end = LocalDateTime.of(2026, 9, 8, 18, 0);
        lenient().when(resolver.resolve(DEVICE)).thenReturn(endpoint(REPLAY_URL));
    }

    private OnvifEndpointResolver.OnvifEndpoint endpoint(String replayUrl) {
        return new OnvifEndpointResolver.OnvifEndpoint("http://192.0.2.64/onvif/device",
                "http://192.0.2.64/onvif/media", "http://192.0.2.64/onvif/ptz",
                "http://192.0.2.64/onvif/event", "http://192.0.2.64/onvif/search",
                replayUrl, "Profile_1", "admin", "secret");
    }

    private DeviceRecordResultVO record(String token) {
        return DeviceRecordResultVO.builder()
                .deviceIdentification(DEVICE).channelIdentification(CHANNEL)
                .startTime(start).endTime(end).recordIdentification(token).build();
    }

    @Test
    @DisplayName("起播走 GetReplayUri 拿到的地址，且落在回放会话而不是实时会话")
    void shouldProxyReplayUriUnderPlaybackSession() {
        when(searchService.listRecords(DEVICE, CHANNEL, start, end))
                .thenReturn(List.of(record("SIM_REC_2")));
        when(soapClient.getReplayUri(REPLAY_URL, "admin", "secret", "SIM_REC_2"))
                .thenReturn("rtsp://192.0.2.64:554/replay?token=SIM_REC_2");
        StreamInfo expected = new StreamInfo();
        when(rtspPlayService.proxyUrl(eq(DEVICE), eq(CHANNEL),
                eq("rtsp://192.0.2.64:554/replay?token=SIM_REC_2"),
                eq(InviteSessionTypeEnum.PLAYBACK.getValue()))).thenReturn(expected);

        assertThat(service.startPlayback(DEVICE, CHANNEL, start, end)).isSameAs(expected);
    }

    @Test
    @DisplayName("所选时段没有录像时明确报错，不去拉一路空流")
    void shouldFailWhenNoRecordingInWindow() {
        when(searchService.listRecords(DEVICE, CHANNEL, start, end)).thenReturn(List.of());

        assertThatThrownBy(() -> service.startPlayback(DEVICE, CHANNEL, start, end))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("没有录像");
        verify(rtspPlayService, org.mockito.Mockito.never())
                .proxyUrl(any(), any(), any(), any());
    }

    @Test
    @DisplayName("设备没报 Replay 服务就是不支持，不能靠 Search 有没有来判断")
    void shouldReportSupportFromReplayServiceOnly() {
        assertThat(service.isSupported(DEVICE)).isTrue();

        when(resolver.resolve(DEVICE)).thenReturn(endpoint(null));
        assertThat(service.isSupported(DEVICE)).isFalse();

        assertThatThrownBy(() -> service.startPlayback(DEVICE, CHANNEL, start, end))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("Profile G");
    }

    @Test
    @DisplayName("停止回放停的是回放会话，不能把实时预览一起停掉")
    void shouldStopOnlyPlaybackSession() {
        service.stopPlayback(DEVICE, CHANNEL);

        verify(rtspPlayService).stop(DEVICE, CHANNEL, InviteSessionTypeEnum.PLAYBACK.getValue());
    }
}
