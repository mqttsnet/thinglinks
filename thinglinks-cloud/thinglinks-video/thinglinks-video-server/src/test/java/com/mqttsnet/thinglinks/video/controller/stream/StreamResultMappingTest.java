package com.mqttsnet.thinglinks.video.controller.stream;

import com.mqttsnet.thinglinks.video.service.stream.SnapshotService;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamURL;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.controller.device.VideoDeviceAccessGuard;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.DownloadService;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackRequestGuard;
import com.mqttsnet.thinglinks.video.vo.result.stream.PlayResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.PlaybackResultVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.DownloadSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.PlaySaveVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.PlaybackSaveVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StreamResultMappingTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";
    private static final String STREAM_ID = "0123400001";

    @Test
    void streamInfoBuilderKeepsRealChannelAndBuildsSecureWebSocketFlv() {
        StreamInfoService service = new StreamInfoService(
                mock(StreamInfoManager.class), mock(VideoMediaServerService.class));
        VideoMediaServerResultDTO mediaServer = new VideoMediaServerResultDTO()
                .setMediaIdentification("zlm-synthetic")
                .setHost("192.0.2.55")
                .setStreamHost("media.example.invalid")
                .setHttpPort(80)
                .setHttpSslPort(443)
                .setWsFlvPort(8080)
                .setWsFlvSslPort(8443);

        StreamInfo result = service.buildStreamInfo(
                mediaServer, DEVICE_ID, CHANNEL_ID, "rtp", STREAM_ID, "synthetic-call-id");

        assertEquals(CHANNEL_ID, result.getChannelIdentification());
        assertEquals(STREAM_ID, result.getStream());
        assertNotNull(result.getWss_flv());
        assertEquals("wss", result.getWss_flv().getProtocol());
        assertEquals("media.example.invalid", result.getWss_flv().getHost());
        assertEquals(8443, result.getWss_flv().getPort());
        assertEquals("wss://media.example.invalid:8443/rtp/0123400001.live.flv?callId=synthetic-call-id",
                result.getWss_flv().getUrl());
    }


    /**
     * 当前登录人看得见的那台设备。控制类接口先过设备闸门，再用闸门查出来的这一行解析协议。
     */
    private static final VideoDeviceResultVO ACCESSIBLE_DEVICE = new VideoDeviceResultVO();

    /**
     * 设备在数据范围内时的闸门。
     *
     * @return 放行的闸门
     */
    private VideoDeviceAccessGuard accessibleGuard() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        lenient().when(devices.getByDeviceIdentification(DEVICE_ID)).thenReturn(ACCESSIBLE_DEVICE);
        return new VideoDeviceAccessGuard(devices);
    }

    @Test
    void playControllerReturnsRealChannelAndSecureFlv() {
        DeviceProtocolResolver protocolResolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        PlayController controller = new PlayController(protocolResolver, accessibleGuard(), mock(SnapshotService.class));
        StreamInfo streamInfo = streamInfo();
        when(protocolResolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        when(protocol.startRealPlay(DEVICE_ID, CHANNEL_ID)).thenReturn(streamInfo);

        R<PlayResultVO> response = controller.play(PlaySaveVO.builder()
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .build());

        assertEquals(CHANNEL_ID, response.getData().getChannelIdentification());
        assertEquals(STREAM_ID, response.getData().getStream());
        assertSecureFlvValue(response.getData().getWssFlv());
    }

    @Test
    void playbackControllerReturnsPlaybackResultWithRealChannelAndSecureFlv() {
        DeviceProtocolResolver protocolResolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        PlaybackController controller = new PlaybackController(
                protocolResolver, mock(PlaybackRequestGuard.class), accessibleGuard());
        StreamInfo streamInfo = streamInfo();
        LocalDateTime start = LocalDateTime.of(2026, 8, 29, 9, 0);
        LocalDateTime end = start.plusMinutes(5);
        when(protocolResolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        when(protocol.startPlayback(DEVICE_ID, CHANNEL_ID, start, end)).thenReturn(streamInfo);

        R<PlaybackResultVO> response = controller.playback(PlaybackSaveVO.builder()
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .startTime(start)
                .endTime(end)
                .build());

        assertEquals(CHANNEL_ID, response.getData().getChannelIdentification());
        assertEquals(STREAM_ID, response.getData().getStream());
        assertSecureFlvValue(response.getData().getWssFlv());
    }

    @Test
    void downloadControllerReturnsPlaybackResultWithRealChannelAndSecureFlv() {
        DownloadService downloadService = mock(DownloadService.class);
        DownloadController controller = new DownloadController(downloadService);
        StreamInfo streamInfo = streamInfo();
        LocalDateTime start = LocalDateTime.of(2026, 8, 29, 10, 0);
        LocalDateTime end = start.plusMinutes(5);
        when(downloadService.download(DEVICE_ID, CHANNEL_ID, start, end, 4)).thenReturn(streamInfo);

        R<PlaybackResultVO> response = controller.download(DownloadSaveVO.builder()
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .startTime(start)
                .endTime(end)
                .downloadSpeed(4)
                .build());

        assertEquals(CHANNEL_ID, response.getData().getChannelIdentification());
        assertEquals(STREAM_ID, response.getData().getStream());
        assertSecureFlvValue(response.getData().getWssFlv());
    }

    private void assertSecureFlvValue(StreamURL actual) {
        assertNotNull(actual);
        assertEquals("wss", actual.getProtocol());
        assertEquals("media.example.invalid", actual.getHost());
        assertEquals(8443, actual.getPort());
        assertEquals("wss://media.example.invalid:8443/rtp/0123400001.live.flv", actual.getUrl());
    }

    private StreamInfo streamInfo() {
        StreamInfo streamInfo = new StreamInfo();
        streamInfo.setDeviceIdentification(DEVICE_ID);
        streamInfo.setChannelIdentification(CHANNEL_ID);
        streamInfo.setApp("rtp");
        streamInfo.setStream(STREAM_ID);
        streamInfo.setHost("media.example.invalid");
        streamInfo.setWss_flv(new StreamURL("wss", "media.example.invalid", 8443,
                "rtp/" + STREAM_ID + ".live.flv"));
        return streamInfo;
    }
}
