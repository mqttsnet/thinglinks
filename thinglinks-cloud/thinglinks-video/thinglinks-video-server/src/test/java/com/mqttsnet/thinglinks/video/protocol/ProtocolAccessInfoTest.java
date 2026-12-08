package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078ControlCommander;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078MediaServer;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808SignalServer;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.onvif.OnvifDeviceControlService;
import com.mqttsnet.thinglinks.video.onvif.OnvifAlarmService;
import com.mqttsnet.thinglinks.video.onvif.OnvifPtzService;
import com.mqttsnet.thinglinks.video.onvif.OnvifRecordingSearchService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlayService;
import com.mqttsnet.thinglinks.video.onvif.OnvifPlaybackService;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlaybackUrlBuilder;
import com.mqttsnet.thinglinks.video.vo.result.device.ProtocolAccessResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 「服务配置 → 接入协议」页面的数据源。
 *
 * <p>让用户看到平台监听在哪、协议起没起来，而不必翻日志。这里钉住三件事：
 * 端口起不来时要说清是哪一个端口没起来（信令和媒体是两个端口，只说「不可用」没法排查）；
 * 拉流型协议不能凭空编出监听端口；能力位与协议实际状态一致。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class ProtocolAccessInfoTest {

    private Jt1078AccessProtocol jt1078(boolean signalUp, boolean mediaUp) {
        return jt1078(signalUp, mediaUp, "203.0.113.8");
    }

    /**
     * @param publicHost 终端可达的平台地址；传 null 模拟未配置
     */
    private Jt1078AccessProtocol jt1078(boolean signalUp, boolean mediaUp, String publicHost) {
        Jt1078Config config = new Jt1078Config();
        config.setMediaPort(7612);
        Jt1078MediaServer mediaServer = mock(Jt1078MediaServer.class);
        Jt808SignalServer signalServer = mock(Jt808SignalServer.class);
        lenient().when(mediaServer.isRunning()).thenReturn(mediaUp);
        lenient().when(signalServer.isRunning()).thenReturn(signalUp);
        Jt1078PlayCommander playCommander = mock(Jt1078PlayCommander.class);
        lenient().when(playCommander.adapterName()).thenReturn("EmbeddedJt1078GatewayAdapter");
        SipConfig sipConfig = new SipConfig();
        sipConfig.setPublicHost(publicHost);
        return new Jt1078AccessProtocol(playCommander, mock(Jt1078ControlCommander.class), config,
                sipConfig, mediaServer, signalServer, mock(StreamInfoManager.class),
                mock(StreamReadyAwaiter.class), mock(Jt1078StreamPreparer.class),
                mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));
    }

    @Test
    void jt1078ListsBothPortsWithTheAdvertisedAddress() {
        ProtocolAccessResultVO info = jt1078(true, true).accessInfo();

        assertTrue(info.getAvailable());
        assertNull(info.getUnavailableReason());
        assertEquals("LISTEN", info.getAccessMode());
        assertEquals(2, info.getEndpoints().size());
        assertEquals(7611, info.getEndpoints().get(0).port());
        assertEquals(7612, info.getEndpoints().get(1).port());
        // 对外地址取 sip.public-host，与国标共用
        assertEquals("203.0.113.8", info.getEndpoints().get(0).address());
        assertEquals("EmbeddedJt1078GatewayAdapter", info.getAdapter());
    }

    @Test
    void aDeadMediaPortIsNamedSpecificallyNotJustReportedAsUnavailable() {
        ProtocolAccessResultVO info = jt1078(true, false).accessInfo();

        assertFalse(info.getAvailable());
        // 信令和媒体是两个端口，只说「不可用」没法排查
        assertTrue(info.getUnavailableReason().contains("媒体端口"), info.getUnavailableReason());
        assertFalse(info.getUnavailableReason().contains("信令与媒体端口均"), info.getUnavailableReason());
    }

    @Test
    void aDeadSignalPortIsNamedSpecifically() {
        ProtocolAccessResultVO info = jt1078(false, true).accessInfo();

        assertTrue(info.getUnavailableReason().contains("信令端口"), info.getUnavailableReason());
    }

    @Test
    void bothPortsDownIsReportedAsSuch() {
        ProtocolAccessResultVO info = jt1078(false, false).accessInfo();

        assertTrue(info.getUnavailableReason().contains("均未启动"), info.getUnavailableReason());
    }

    @Test
    void portsUpWithoutAReachableMediaAddressIsNotReportedAsAvailable() {
        // 端口起来了但没有终端可达的地址：下发 0x9101 时不知道该告诉终端往哪推。
        // 这时若报「可用」，页面会出现「可用但所有能力都是关的」且不给原因，
        // 现场只能靠猜。可用性与能力位必须用同一个判据。
        Jt1078AccessProtocol protocol = jt1078(true, true, null);

        ProtocolAccessResultVO info = protocol.accessInfo();

        assertFalse(info.getAvailable());
        assertTrue(info.getUnavailableReason().contains("media-ip"), info.getUnavailableReason());
        assertFalse(info.getCapabilities().realPlay());
    }

    @Test
    void aPullBasedProtocolDoesNotInventListeningPorts() {
        RtspAccessProtocol rtsp = new RtspAccessProtocol(mock(RtspPlayService.class),
                mock(RtspPlaybackUrlBuilder.class), mock(VideoDeviceService.class));

        ProtocolAccessResultVO info = rtsp.accessInfo();

        assertEquals("PULL", info.getAccessMode());
        assertTrue(info.getEndpoints().isEmpty(), "拉流型协议不该编出监听端口");
        assertTrue(info.getAvailable());
        assertNotNull(info.getGuidance());
    }

    @Test
    void onvifCapabilitiesMatchTheProtocolItself() {
        OnvifAccessProtocol onvif = new OnvifAccessProtocol(mock(RtspPlayService.class),
                mock(OnvifPtzService.class), mock(OnvifDeviceControlService.class),
                mock(OnvifAlarmService.class), mock(OnvifRecordingSearchService.class),
                mock(OnvifPlaybackService.class));

        ProtocolAccessResultVO info = onvif.accessInfo();

        assertEquals(onvif.supportsRealPlay(), info.getCapabilities().realPlay());
        assertEquals(onvif.supportsPtz(), info.getCapabilities().ptz());
        assertEquals(onvif.supportsPlayback(), info.getCapabilities().playback());
    }
}
