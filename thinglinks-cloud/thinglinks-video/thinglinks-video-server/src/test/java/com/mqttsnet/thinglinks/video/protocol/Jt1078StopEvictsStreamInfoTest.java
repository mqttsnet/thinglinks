package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078ControlCommander;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078MediaServer;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808SignalServer;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Description:
 * JT/T 1078 停止播放时清掉缓存的取流地址。
 *
 * <p>取流地址在流就绪时写进缓存。停止时不清，下一次点播会命中这条旧记录直接返回，
 * 而那路流早已在节点上销毁——调用方拿地址去拉得到 401（播放鉴权按 SSRC 判，旧 SSRC 已还回池子）。
 * 国标、RTSP 与 1078 的停止路径都必须清，否则表现是「停完再点播必定 401」。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@ExtendWith(MockitoExtension.class)
class Jt1078StopEvictsStreamInfoTest {

    private static final String SIM = "13800138000";

    @Test
    void stoppingRealPlayEvictsThePlayAddress() {
        StreamInfoManager streamInfoManager = mock(StreamInfoManager.class);

        protocol(streamInfoManager).stopRealPlay(SIM, SIM + "_1");

        verify(streamInfoManager).remove(SIM, "1", InviteSessionTypeEnum.PLAY.getValue());
    }

    @Test
    void stoppingPlaybackEvictsThePlaybackAddress() {
        StreamInfoManager streamInfoManager = mock(StreamInfoManager.class);

        protocol(streamInfoManager).stopPlayback(SIM, SIM + "_2");

        // 回放与实时的地址存在不同的键上，清错键等于没清
        verify(streamInfoManager).remove(SIM, "2", InviteSessionTypeEnum.PLAYBACK.getValue());
    }

    @Test
    void cacheEvictionFailureDoesNotBreakStopping() {
        StreamInfoManager streamInfoManager = mock(StreamInfoManager.class);
        doThrow(new IllegalStateException("redis down"))
                .when(streamInfoManager).remove(any(), any(), any());
        Jt1078StreamPreparer preparer = mock(Jt1078StreamPreparer.class);

        // 节点侧资源已经释放，缓存最坏是等它自己过期，不能让停止流程整体失败
        protocol(streamInfoManager, preparer).stopRealPlay(SIM, SIM + "_1");

        verify(preparer).release(any(), any(Integer.class), any());
    }

    private Jt1078AccessProtocol protocol(StreamInfoManager streamInfoManager) {
        return protocol(streamInfoManager, mock(Jt1078StreamPreparer.class));
    }

    private Jt1078AccessProtocol protocol(StreamInfoManager streamInfoManager,
                                          Jt1078StreamPreparer preparer) {
        return new Jt1078AccessProtocol(
                mock(Jt1078PlayCommander.class), mock(Jt1078ControlCommander.class),
                new Jt1078Config(), new SipConfig(), mock(Jt1078MediaServer.class),
                mock(Jt808SignalServer.class), streamInfoManager,
                mock(StreamReadyAwaiter.class), preparer,
                mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));
    }
}
