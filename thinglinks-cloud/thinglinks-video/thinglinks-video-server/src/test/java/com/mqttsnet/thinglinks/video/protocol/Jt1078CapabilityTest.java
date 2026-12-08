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
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Description:
 * JT/T 1078 的能力位。
 *
 * <p>这些取值直接决定 /videoDevice/capability 的返回，也就决定前端给不给入口。
 * 报得太保守，功能做好了用户也点不到；报得太乐观，用户点下去只能等一个必然的超时。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@ExtendWith(MockitoExtension.class)
class Jt1078CapabilityTest {

    @Test
    @DisplayName("媒体链路就绪时，点播/回放/对讲三个入口一起给")
    void streamCapabilitiesFollowTheMediaPath() {
        Jt1078AccessProtocol protocol = protocol(true, "10.0.0.1", 5062, true);

        assertTrue(protocol.supportsRealPlay());
        assertTrue(protocol.supportsPlayback());
        // 对讲两个方向都压在媒体链路上：终端往媒体端口推麦克风音频，
        // 坐席的声音由平台在同一条连接上按 1078 音频帧写回去
        assertTrue(protocol.supportsBroadcast());
    }

    @Test
    @DisplayName("媒体端口没绑上，三个入口一起收")
    void streamCapabilitiesAreOffWhenTheMediaPortIsDown() {
        Jt1078AccessProtocol protocol = protocol(false, "10.0.0.1", 5062, true);

        assertFalse(protocol.supportsRealPlay());
        assertFalse(protocol.supportsPlayback());
        assertFalse(protocol.supportsBroadcast());
    }

    @Test
    @DisplayName("没有终端可达的地址就不报对讲：下发的推流地址终端连不上")
    void broadcastIsOffWithoutAReachableMediaAddress() {
        assertFalse(protocol(true, "", 5062, true).supportsBroadcast());
        assertFalse(protocol(true, "10.0.0.1", 0, true).supportsBroadcast());
    }

    @Test
    @DisplayName("云台只看信令，不跟着媒体链路走")
    void ptzOnlyNeedsTheSignallingPort() {
        // 只想转个镜头的场景不该被「媒体没配好」挡住
        assertTrue(protocol(false, "", 0, true).supportsPtz());
        assertFalse(protocol(true, "10.0.0.1", 5062, false).supportsPtz());
    }

    @Test
    @DisplayName("标准里没有预置位，任何情况都不报支持")
    void presetQueryIsNeverSupported() {
        assertFalse(protocol(true, "10.0.0.1", 5062, true).supportsPresetQuery());
    }

    private Jt1078AccessProtocol protocol(boolean mediaRunning, String mediaIp,
                                          int mediaPort, boolean signalRunning) {
        Jt1078MediaServer mediaServer = mock(Jt1078MediaServer.class);
        lenient().when(mediaServer.isRunning()).thenReturn(mediaRunning);
        Jt808SignalServer signalServer = mock(Jt808SignalServer.class);
        lenient().when(signalServer.isRunning()).thenReturn(signalRunning);
        Jt1078Config config = new Jt1078Config();
        config.setMediaIp(mediaIp);
        config.setMediaPort(mediaPort);
        return new Jt1078AccessProtocol(
                mock(Jt1078PlayCommander.class), mock(Jt1078ControlCommander.class),
                config, new SipConfig(), mediaServer, signalServer,
                mock(StreamInfoManager.class), mock(StreamReadyAwaiter.class),
                mock(Jt1078StreamPreparer.class), mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));
    }
}
