package com.mqttsnet.thinglinks.video.config.gb28181;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 对外接入地址的解析与绑定契约。
 *
 * <p>Nacos 里写的是 {@code public-host: ${SIP_PUBLIC_HOST:}}，未注入环境变量时
 * 绑定进来的是**空字符串**而不是缺省。本地开发不配环境变量必须照常启动，
 * 所以这两条要钉住：空串能安全绑定，且回落到扫描到的网卡地址与监听端口。
 */
@DisplayName("SIP 对外接入地址")
class SipConfigPublicEndpointTest {

    private static final String SCANNED = "192.168.1.84";

    @Test
    @DisplayName("本地开发：两个变量都不注入时空串安全绑定并回落")
    void blankEnvironmentBindsAndFallsBack() {
        SipConfig config = bind(Map.of(
                "sip.port", "5060",
                "sip.public-host", "",
                "sip.public-port", ""));

        // 两种类型的空串绑定结果不同，这正是 resolvePublicHost 必须判 isBlank
        // 而不能只判 null 的原因——只判 null 的话空串会被当成有效地址写进 Via/Contact。
        assertEquals("", config.getPublicHost(), "String 的空串绑定成空串，不是 null");
        assertNull(config.getPublicPort(), "Integer 的空串绑定成 null，不抛转换异常");

        assertEquals(SCANNED, config.resolvePublicHost(SCANNED), "回落到扫描到的网卡地址");
        assertEquals(5060, config.resolvePublicPort(), "回落到监听端口");
    }

    @Test
    @DisplayName("同机多实例：注入宿主映射后的地址与端口")
    void injectedEndpointWins() {
        SipConfig config = bind(Map.of(
                "sip.port", "5060",
                "sip.public-host", "203.0.113.10",
                "sip.public-port", "15060"));

        assertEquals("203.0.113.10", config.resolvePublicHost(SCANNED));
        assertEquals(15060, config.resolvePublicPort(), "对外端口与容器内监听端口不同");
    }

    @Test
    @DisplayName("只注入地址不注入端口：端口回落到监听端口")
    void hostOnlyKeepsListenPort() {
        SipConfig config = bind(Map.of(
                "sip.port", "5060",
                "sip.public-host", "203.0.113.10"));

        assertEquals("203.0.113.10", config.resolvePublicHost(SCANNED));
        assertEquals(5060, config.resolvePublicPort());
    }

    @Test
    @DisplayName("地址两侧空白被裁掉，避免写进 Via 的地址带空格")
    void hostIsTrimmed() {
        SipConfig config = bind(Map.of(
                "sip.port", "5060",
                "sip.public-host", "  203.0.113.10  "));

        assertEquals("203.0.113.10", config.resolvePublicHost(SCANNED));
    }

    private static SipConfig bind(Map<String, String> properties) {
        ConfigurationPropertySource source =
                new MapConfigurationPropertySource(new HashMap<>(properties));
        return new Binder(source)
                .bind("sip", SipConfig.class)
                .orElseThrow(() -> new AssertionError("sip 配置绑定失败"));
    }
}
