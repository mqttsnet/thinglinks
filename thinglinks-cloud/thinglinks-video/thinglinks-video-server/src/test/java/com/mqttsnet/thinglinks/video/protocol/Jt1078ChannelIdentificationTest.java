package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Description:
 * JT/T 1078 通道标识到逻辑通道号的解析。
 *
 * <p>平台生成的通道标识是「手机号_通道号」——通道标识要在租户内全局唯一，两台车都用裸「1」会互相顶掉。
 * 而报文里能带的只有那个通道号。整串直接 parse 会得到 null 并报「无效的通道号」，
 * 用户从前端选了通道却被告知通道号非法。
 *
 * <p>另一头是超范围值：{@code NumberUtil.parseInt} 对越界数字静默截断成 32 位
 * （{@code 13800138000} → {@code 915236112}，低字节 16），下发指令取低 8 位、平台按完整值登记转推会话，
 * 两边的键从此对不上，媒体包被静默丢弃，最后超时报「设备未推流」。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@ExtendWith(MockitoExtension.class)
class Jt1078ChannelIdentificationTest {

    private static final String SIM = "13800138000";

    @Test
    void platformGeneratedChannelIdentificationResolvesToItsLogicalChannelNo() {
        Jt1078ControlCommander controlCommander = mock(Jt1078ControlCommander.class);

        protocol(controlCommander).pausePlayback(SIM, SIM + "_3");

        verify(controlCommander).playbackControl(SIM, 3, 1, 0);
    }

    @Test
    void bareChannelNumberStillWorksForDirectApiCalls() {
        Jt1078ControlCommander controlCommander = mock(Jt1078ControlCommander.class);

        protocol(controlCommander).resumePlayback(SIM, "2");

        verify(controlCommander).playbackControl(SIM, 2, 0, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"13800138000", "0", "256", SIM + "_0", SIM + "_256", SIM + "_abc", ""})
    void outOfRangeOrUnparsableChannelIsRejectedAtTheEntrance(String channelIdentification) {
        Jt1078ControlCommander controlCommander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = protocol(controlCommander);

        assertThrows(BizException.class, () -> protocol.pausePlayback(SIM, channelIdentification));

        // 放过去就会造出一条永远匹配不上的转推会话，故障现象是「终端不推流」而不是「通道号非法」
        verifyNoInteractions(controlCommander);
    }

    private Jt1078AccessProtocol protocol(Jt1078ControlCommander controlCommander) {
        return new Jt1078AccessProtocol(
                mock(Jt1078PlayCommander.class), controlCommander,
                new Jt1078Config(), new SipConfig(), mock(Jt1078MediaServer.class),
                mock(Jt808SignalServer.class), mock(StreamInfoManager.class),
                mock(StreamReadyAwaiter.class), mock(Jt1078StreamPreparer.class),
                mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));
    }
}
