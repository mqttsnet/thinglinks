package com.mqttsnet.thinglinks.broker.ws.session;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WS 上行 topic 归属判定测试。
 *
 * <p>这是一条安全控制:判错方向的后果是"设备 A 能往设备 B 名下写数据"(放行过宽)
 * 或"存量设备集体上不了行"(收得过紧),两边都不能只靠肉眼过。
 *
 * @author mqttsnet
 */
@DisplayName("WS 上行 topic 归属判定")
class WsTopicOwnershipTest {

    private static final String SELF = "dev-001";

    @Nested
    @DisplayName("平台标准 topic")
    class PlatformTopic {

        @Test
        @DisplayName("发自己名下的各类 topic ── 全部放行")
        void allowsOwnTopics() {
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-001/datas")).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-001/commandResponse")).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-001/topo/add")).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-001/topo/otaReport")).isTrue();
            // sdkVersion 段是设备自报的，任意值都不影响归属判定
            assertThat(WsTopicOwnership.allows(SELF, "/v99/devices/dev-001/datas")).isTrue();
        }

        @Test
        @DisplayName("发别人名下的 topic ── 拒绝(核心越权场景)")
        void rejectsOtherDeviceTopic() {
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-002/datas")).isFalse();
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-002/topo/add")).isFalse();
        }

        @Test
        @DisplayName("前缀 / 后缀相近的设备标识不能蒙混过关")
        void rejectsPartialMatch() {
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-0011/datas")).isFalse();
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/xdev-001/datas")).isFalse();
        }

        @Test
        @DisplayName("会话缺设备标识 ── 保守拒绝,不放行")
        void rejectsWhenSessionHasNoDevice() {
            assertThat(WsTopicOwnership.allows(null, "/v1/devices/dev-001/datas")).isFalse();
            assertThat(WsTopicOwnership.allows("", "/v1/devices/dev-001/datas")).isFalse();
            assertThat(WsTopicOwnership.allows("   ", "/v1/devices/dev-001/datas")).isFalse();
        }
    }

    @Nested
    @DisplayName("非平台形状 topic ── 一律放行,交前置转换脚本")
    class NonPlatformTopic {

        @Test
        @DisplayName("无 topic 兜底 # 与厂商私有 topic")
        void allowsVendorTopics() {
            assertThat(WsTopicOwnership.allows(SELF, "#")).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "vendor/raw/frame")).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "/vendor/uplink")).isTrue();
            // 形似但缺尾段,不构成平台 topic
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-002")).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "/v1/devices/dev-002/")).isTrue();
        }

        @Test
        @DisplayName("空 topic 不判越权(上游已另行兜底为 #)")
        void allowsBlankTopic() {
            assertThat(WsTopicOwnership.allows(SELF, null)).isTrue();
            assertThat(WsTopicOwnership.allows(SELF, "")).isTrue();
        }
    }

    @Test
    @DisplayName("claimedDevice 只在平台形状下给出设备段,供日志定位")
    void claimedDeviceExtraction() {
        assertThat(WsTopicOwnership.claimedDevice("/v1/devices/dev-002/datas")).contains("dev-002");
        assertThat(WsTopicOwnership.claimedDevice("#")).isEmpty();
        assertThat(WsTopicOwnership.claimedDevice(null)).isEmpty();
    }

    @Test
    @DisplayName("网关代子设备上报走网关自己的 topic ── 不会被误伤")
    void gatewayReportingForSubDevicesIsNotBlocked() {
        String gateway = "gw-001";
        // 子设备数据在 payload 的 devices[].deviceId 里枚举，topic 用网关标识
        assertThat(WsTopicOwnership.allows(gateway, "/v1/devices/gw-001/datas")).isTrue();
        assertThat(WsTopicOwnership.allows(gateway, "/v1/devices/gw-001/topo/add")).isTrue();
        // 网关若真去写子设备名下的 topic，仍然拦住
        assertThat(WsTopicOwnership.allows(gateway, "/v1/devices/sub-001/datas")).isFalse();
    }
}
