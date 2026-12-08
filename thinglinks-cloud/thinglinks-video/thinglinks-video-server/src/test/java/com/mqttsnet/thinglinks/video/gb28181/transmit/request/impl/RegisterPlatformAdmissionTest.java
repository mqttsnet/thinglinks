package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceRoleEnum;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 注册口令的取值口径。
 * <p>设备可以回落租户共享口令，下级平台不行——共享口令泄漏对设备是多接一台摄像机，
 * 对平台是对方能把上千个通道灌进本平台的目录。
 */
@DisplayName("注册口令取值：平台不回落共享口令")
class RegisterPlatformAdmissionTest {

    private static final String SHARED = "tenant-shared-secret";

    @Test
    @DisplayName("设备有自己的口令时用自己的")
    void deviceUsesItsOwnSecret() {
        assertEquals("device-own", RegisterRequestProcessor.resolveRegisterPassword(
                device(DeviceRoleEnum.DEVICE, "device-own"), tenantConfig()));
    }

    @Test
    @DisplayName("设备没有口令时回落租户共享口令，行为与改动前一致")
    void deviceFallsBackToTenantSecret() {
        assertEquals(SHARED, RegisterRequestProcessor.resolveRegisterPassword(
                device(DeviceRoleEnum.DEVICE, null), tenantConfig()));
    }

    /** 存量行没有 device_role 这一列的取值，必须当设备处理，否则升级即全网拒绝注册。 */
    @Test
    @DisplayName("角色为空按设备处理")
    void nullRoleIsTreatedAsDevice() {
        VideoDeviceResultVO legacy = VideoDeviceResultVO.builder()
                .deviceIdentification("34020000001320000001").build();
        assertEquals(SHARED, RegisterRequestProcessor.resolveRegisterPassword(legacy, tenantConfig()));
    }

    @Test
    @DisplayName("平台有独立口令时用它")
    void platformUsesItsOwnSecret() {
        assertEquals("platform-own", RegisterRequestProcessor.resolveRegisterPassword(
                device(DeviceRoleEnum.PLATFORM, "platform-own"), tenantConfig()));
    }

    /** 这一条是本次改动的要害：平台缺口令要当场拒绝，不能悄悄用共享口令放行。 */
    @Test
    @DisplayName("平台没有独立口令时拒绝注册，绝不回落共享口令")
    void platformWithoutSecretIsRejected() {
        BizException failure = assertThrows(BizException.class,
                () -> RegisterRequestProcessor.resolveRegisterPassword(
                        device(DeviceRoleEnum.PLATFORM, "   "), tenantConfig()));
        assertEquals("下级平台未设置独立认证口令，拒绝注册", failure.getMessage());
    }

    /** 未登记的编号（device 为 null）走共享口令，自动建档路径不受影响。 */
    @Test
    @DisplayName("未登记的编号仍走共享口令")
    void unknownIdentificationUsesTenantSecret() {
        assertEquals(SHARED, RegisterRequestProcessor.resolveRegisterPassword(null, tenantConfig()));
    }

    // ==================== 自动建档开关 ====================

    /** 空值必须按允许处理，否则存量租户一升级就全网拒绝注册。 */
    @Test
    @DisplayName("开关为空时允许自动建档")
    void autoRegisterDefaultsToAllowed() {
        assertTrue(TenantSipConfig.builder().build().allowsDeviceAutoRegister());
    }

    @Test
    @DisplayName("开关为 1 时允许")
    void autoRegisterAllowedWhenOne() {
        assertTrue(TenantSipConfig.builder().allowDeviceAutoRegister(1).build()
                .allowsDeviceAutoRegister());
    }

    @Test
    @DisplayName("开关为 0 时不允许")
    void autoRegisterRefusedWhenZero() {
        assertFalse(TenantSipConfig.builder().allowDeviceAutoRegister(0).build()
                .allowsDeviceAutoRegister());
    }

    // ==================== 通道数闸门的取值 ====================

    /** 没配、配成 0 或负数都取缺省，否则配错一个 0 就把所有设备的目录同步挡死。 */
    @Test
    @DisplayName("通道数上限空值与非正数取缺省 64")
    void channelLimitFallsBackToDefault() {
        assertEquals(64, TenantSipConfig.builder().build().effectiveAutoRegisterChannelLimit());
        assertEquals(64, TenantSipConfig.builder().autoRegisterChannelLimit(0).build()
                .effectiveAutoRegisterChannelLimit());
        assertEquals(64, TenantSipConfig.builder().autoRegisterChannelLimit(-1).build()
                .effectiveAutoRegisterChannelLimit());
    }

    /** 大路数 NVR 合法存在，配多少就是多少。 */
    @Test
    @DisplayName("通道数上限按配置取值")
    void channelLimitUsesConfiguredValue() {
        assertEquals(256, TenantSipConfig.builder().autoRegisterChannelLimit(256).build()
                .effectiveAutoRegisterChannelLimit());
    }

    private VideoDeviceResultVO device(DeviceRoleEnum role, String secret) {
        return VideoDeviceResultVO.builder()
                .deviceIdentification("34020000001320000001")
                .deviceRole(role.getValue())
                .authSecret(secret)
                .build();
    }

    private TenantSipConfig tenantConfig() {
        return TenantSipConfig.builder().sipId("34020000002000000001").password(SHARED).build();
    }
}
