package com.mqttsnet.thinglinks.bridge.match.strategy;

import com.mqttsnet.thinglinks.bridge.matcher.BridgeMatchConfig;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("桥接规则设备条件")
class DeviceFilterStrategyTest {

    private static final String DEVICE = "5335738583568385";

    private final DeviceFilterStrategy strategy = new DeviceFilterStrategy();

    @ParameterizedTest(name = "配置 [{0}]")
    @ValueSource(strings = {"all", "*"})
    @DisplayName("选择全部设备时任意设备都命中")
    void wildcardMatchesAnyDevice(String wildcard) {
        BridgeMatchConfig cfg = devices(List.of(wildcard));

        assertTrue(strategy.appliesTo(cfg));
        assertTrue(strategy.match(envelope(DEVICE), cfg).isHit());
        assertTrue(strategy.match(envelope("another-device"), cfg).isHit());
    }

    @Test
    @DisplayName("指定设备时只有列表中的设备命中")
    void explicitDevicesMatchOnlyListed() {
        BridgeMatchConfig cfg = devices(List.of(DEVICE, "5562772853313536"));

        assertTrue(strategy.match(envelope(DEVICE), cfg).isHit());
        assertFalse(strategy.match(envelope("another-device"), cfg).isHit());
    }

    @Test
    @DisplayName("指定设备时消息没有设备标识不命中")
    void explicitDevicesRejectBlankDevice() {
        BridgeMatchConfig cfg = devices(List.of(DEVICE));

        assertFalse(strategy.match(envelope(null), cfg).isHit());
        assertFalse(strategy.match(envelope(" "), cfg).isHit());
    }

    @Test
    @DisplayName("没有填写设备条件时不参与匹配")
    void emptyFilterDoesNotApply() {
        assertFalse(strategy.appliesTo(devices(List.of())));
        assertFalse(strategy.appliesTo(new BridgeMatchConfig()));
    }

    @Test
    @DisplayName("设备标签尚未实现，即使同时选了全部设备也不放行")
    void tagsStayFailClosed() {
        BridgeMatchConfig cfg = BridgeMatchConfig.builder()
                .deviceFilter(BridgeMatchConfig.DeviceFilter.builder()
                        .deviceIdentifications(List.of("all"))
                        .tagsAny(List.of("机房"))
                        .build())
                .build();

        assertFalse(strategy.match(envelope(DEVICE), cfg).isHit());
    }

    private static BridgeMatchConfig devices(List<String> ids) {
        return BridgeMatchConfig.builder()
                .deviceFilter(BridgeMatchConfig.DeviceFilter.builder().deviceIdentifications(ids).build())
                .build();
    }

    private static BridgeMessageEnvelope envelope(String deviceIdentification) {
        BridgeMessageEnvelope env = new BridgeMessageEnvelope();
        env.setDeviceIdentification(deviceIdentification);
        return env;
    }
}
