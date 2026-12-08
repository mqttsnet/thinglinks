package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceAccessProtocolFactoryTest {

    @Test
    void strictStringLookupRejectsMissingAndUnknownProtocols() {
        DeviceAccessProtocolFactory factory = factoryWithGbOnly();

        assertThrows(BizException.class, () -> factory.getProtocol((String) null));
        assertThrows(BizException.class, () -> factory.getProtocol(""));
        assertThrows(BizException.class, () -> factory.getProtocol("   "));
        assertThrows(BizException.class, () -> factory.getProtocol("UNKNOWN"));
    }

    @Test
    void defaultLookupFallsBackToGbOnlyForMissingValues() {
        DeviceAccessProtocol gb = protocol(AccessProtocolEnum.GB28181);
        DeviceAccessProtocolFactory factory = new DeviceAccessProtocolFactory(List.of(gb));

        assertSame(gb, factory.getProtocolOrDefault(null));
        assertSame(gb, factory.getProtocolOrDefault(""));
        assertSame(gb, factory.getProtocolOrDefault("   "));
    }

    @Test
    void defaultLookupFailsFastForUnknownAndKnownButUnregisteredProtocols() {
        DeviceAccessProtocolFactory factory = factoryWithGbOnly();

        assertThrows(BizException.class, () -> factory.getProtocolOrDefault("UNKNOWN"));
        assertThrows(BizException.class, () -> factory.getProtocolOrDefault("ONVIF"));
    }

    @Test
    void everyProtocolValueHasAnImplementation() {
        // 没有实现的取值是「前端能选、选了必失败」：DeviceAccessProtocolFactory.getProtocol
        // 只会抛「不支持的设备接入协议」。
        //
        // 这条断言的是「枚举取值集合 == 有实现的协议集合」。加新取值又忘了写实现时它会红，
        // 报出来的正是那个选了会失败的取值。
        Set<AccessProtocolEnum> implemented = EnumSet.of(
                AccessProtocolEnum.GB28181,
                AccessProtocolEnum.ONVIF,
                AccessProtocolEnum.JT1078,
                AccessProtocolEnum.RTSP);

        Set<AccessProtocolEnum> declared = EnumSet.allOf(AccessProtocolEnum.class);
        Set<AccessProtocolEnum> withoutImpl = EnumSet.copyOf(declared);
        withoutImpl.removeAll(implemented);

        assertTrue(withoutImpl.isEmpty(),
                "下列取值没有 DeviceAccessProtocol 实现，选中即抛「不支持的设备接入协议」: " + withoutImpl
                        + "。要么补实现，要么把取值从枚举里删掉。");

        Set<AccessProtocolEnum> stale = EnumSet.copyOf(implemented);
        stale.removeAll(declared);
        assertTrue(stale.isEmpty(), "本测试列了已不存在的取值，自己该更新了: " + stale);
    }

    @Test
    void factoryRejectsProtocolValuesThatWereRemoved() {
        // 存量库里可能还留着已删取值的字符串。行为要求是「明确报错」而不是静默落到默认协议，
        // 否则一台配着 PELCO_D 的设备会被当成国标设备去发 SIP。
        DeviceAccessProtocolFactory factory = factoryWithGbOnly();

        for (String removed : new String[]{"SIP", "PELCO_D", "PELCO_P"}) {
            assertThrows(BizException.class, () -> factory.getProtocol(removed),
                    removed + " 应当被明确拒绝");
            assertThrows(BizException.class, () -> factory.getProtocolOrDefault(removed),
                    removed + " 不能静默回落到默认协议");
        }
    }

    private DeviceAccessProtocolFactory factoryWithGbOnly() {
        return new DeviceAccessProtocolFactory(List.of(protocol(AccessProtocolEnum.GB28181)));
    }

    private DeviceAccessProtocol protocol(AccessProtocolEnum type) {
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        when(protocol.getProtocolType()).thenReturn(type);
        return protocol;
    }
}
