package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 对讲的协议分派。
 *
 * <p>拆分的目的就是「加一种协议碰不到别的协议」，所以这里钉的是分派本身：
 * 挑对策略、挑不到时的兜底、以及国标故意不注册音频下发实现——它走自己的原路。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@ExtendWith(MockitoExtension.class)
class TalkProtocolDispatchTest {

    private static final String DEVICE = "13800138000";

    @Test
    void deviceProtocolPicksItsOwnStrategy() {
        TalkProtocolStrategy gb = strategy(AccessProtocolEnum.GB28181.getValue());
        TalkProtocolStrategy jt = strategy(AccessProtocolEnum.JT1078.getValue());
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        when(deviceService.getByDeviceIdentification(DEVICE))
                .thenReturn(device(AccessProtocolEnum.JT1078.getValue()));

        TalkProtocolStrategy resolved =
                new TalkProtocolStrategyRegistry(deviceService, List.of(gb, jt)).resolve(DEVICE);

        assertSame(jt, resolved);
    }

    @Test
    void deviceWithoutRecordedProtocolFallsBackToGb28181() {
        TalkProtocolStrategy gb = strategy(AccessProtocolEnum.GB28181.getValue());
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        when(deviceService.getByDeviceIdentification(DEVICE)).thenReturn(device(null));

        // 拆分之前对讲只有国标一条路；在注册表提前抛错会把「设备不存在 / 通道不支持」
        // 这些更准确的错误码顶掉——那些判断在策略里，必须让它跑到
        assertSame(gb, new TalkProtocolStrategyRegistry(deviceService, List.of(gb)).resolve(DEVICE));
    }

    @Test
    void protocolWithoutAStrategyIsRejectedRatherThanSilentlyUsingAnotherOne() {
        TalkProtocolStrategy gb = strategy(AccessProtocolEnum.GB28181.getValue());
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        when(deviceService.getByDeviceIdentification(DEVICE))
                .thenReturn(device(AccessProtocolEnum.RTSP.getValue()));
        TalkProtocolStrategyRegistry registry =
                new TalkProtocolStrategyRegistry(deviceService, List.of(gb));

        assertThrows(BizException.class, () -> registry.resolve(DEVICE));
    }

    @Test
    void gb28181RegistersNoMediaStarterSoItKeepsItsOwnRtpStartPath() {
        TalkMediaStarter jt = mediaStarter(AccessProtocolEnum.JT1078.getValue());
        TalkMediaStarterRegistry registry = new TalkMediaStarterRegistry(List.of(jt));

        // 国标的下发连着出站 SSRC 租约与一次性启动语义，搬出来只会把风险引进一条稳定路径
        assertTrue(registry.resolve(session(AccessProtocolEnum.GB28181.getValue())).isEmpty());
        assertTrue(registry.resolve(session(null)).isEmpty(), "存量会话没有协议字段，同样按国标");
        assertEquals(Optional.of(jt), registry.resolve(session(AccessProtocolEnum.JT1078.getValue())));
    }

    @Test
    void sessionCarriesTheProtocolItWasCreatedWith() {
        // 会话建立后设备的接入协议被改过，收尾仍要按当初那一套走，
        // 否则会拿国标的方式去收车载终端的资源
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        TalkProtocolStrategy gb = strategy(AccessProtocolEnum.GB28181.getValue());
        TalkProtocolStrategy jt = strategy(AccessProtocolEnum.JT1078.getValue());
        TalkProtocolStrategyRegistry registry =
                new TalkProtocolStrategyRegistry(deviceService, List.of(gb, jt));

        assertSame(jt, registry.resolve(session(AccessProtocolEnum.JT1078.getValue())));
        assertSame(gb, registry.resolve(session(null)), "存量会话没有协议字段，按国标");
        verifyNoInteractions(deviceService);
    }

    private AudioBroadcastSession session(String protocol) {
        return AudioBroadcastSession.builder().accessProtocol(protocol).build();
    }

    private VideoDeviceResultVO device(String protocol) {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE);
        device.setAccessProtocol(protocol);
        return device;
    }

    private TalkProtocolStrategy strategy(String protocol) {
        TalkProtocolStrategy strategy = mock(TalkProtocolStrategy.class);
        when(strategy.accessProtocol()).thenReturn(protocol);
        return strategy;
    }

    private TalkMediaStarter mediaStarter(String protocol) {
        TalkMediaStarter starter = mock(TalkMediaStarter.class);
        when(starter.accessProtocol()).thenReturn(protocol);
        return starter;
    }
}
