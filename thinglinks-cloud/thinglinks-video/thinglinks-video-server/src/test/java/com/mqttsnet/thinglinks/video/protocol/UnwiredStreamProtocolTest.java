package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078ControlCommander;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078MediaServer;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808SignalServer;

/**
 * <p>JT1078 的能力位不看配置开关，看现实：媒体端口有没有真的监听上。
 *
 * <p>开关式配置会和现实脱节——写着 mock-sdk=false 但厂商 SDK 根本没放进来，
 * 或者端口被占用没绑上，配置照样说「支持」，调用方拿到一个必然失败的入口。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class UnwiredStreamProtocolTest {

    private static final String DEVICE_ID = "13800138000";
    private static final String CHANNEL_ID = "1";
    private static final LocalDateTime START = LocalDateTime.of(2026, 9, 4, 10, 0);

    private Jt1078AccessProtocol jt1078With(boolean mediaServerRunning, Jt1078PlayCommander playCommander) {
        Jt1078Config config = new Jt1078Config();
        config.setMediaIp("192.0.2.90");
        config.setMediaPort(7612);
        Jt1078MediaServer mediaServer = mock(Jt1078MediaServer.class);
        lenient().when(mediaServer.isRunning()).thenReturn(mediaServerRunning);
        return new Jt1078AccessProtocol(playCommander, mock(Jt1078ControlCommander.class), config,
                new SipConfig(), mediaServer, mock(Jt808SignalServer.class),
                mock(StreamInfoManager.class), mock(StreamReadyAwaiter.class),
                mock(Jt1078StreamPreparer.class), mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));
    }

    @Test
    void jt1078IsUnsupportedWhileTheMediaPortIsNotListening() {
        Jt1078PlayCommander playCommander = mock(Jt1078PlayCommander.class);
        // 端口没绑上（例如被占用），终端无处推流
        Jt1078AccessProtocol protocol = jt1078With(false, playCommander);

        assertFalse(protocol.supportsRealPlay());
        assertFalse(protocol.supportsPlayback());
        assertThrows(BizException.class, () -> protocol.startRealPlay(DEVICE_ID, CHANNEL_ID));
        assertThrows(BizException.class,
                () -> protocol.startPlayback(DEVICE_ID, CHANNEL_ID, START, START.plusMinutes(5)));

        // 必须在下发之前就失败，而不是先把指令发出去再让调用方等满超时
        verifyNoInteractions(playCommander);
    }

    @Test
    void jt1078BecomesSupportedOnceTheMediaPortIsActuallyListening() {
        Jt1078AccessProtocol protocol = jt1078With(true, mock(Jt1078PlayCommander.class));

        assertTrue(protocol.supportsRealPlay());
        assertTrue(protocol.supportsPlayback());
    }

}
