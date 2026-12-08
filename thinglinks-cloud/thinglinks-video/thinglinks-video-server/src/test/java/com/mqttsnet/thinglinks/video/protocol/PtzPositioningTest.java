package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.device.PtzCommandEnum;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 云台定位的模型边界。
 *
 * <p>两件事最容易出错，各钉一条：</p>
 *
 * <p><b>一、国标必须是「明确不支持」而不是别的什么。</b>GB/T 28181 的 A50F 前端控制
 * 指令集里没有定位类命令。走到国标设备上时要当场报不支持，不能静默无操作、
 * 也不能落进等应答的同步闭环白等 5 秒。</p>
 *
 * <p><b>二、定位坐标与转动速度不是一套量纲。</b>坐标是 ONVIF PTZ 空间的归一化值
 * （pan/tilt ∈ [-1,1]、zoom ∈ [0,1]），速度是平台的 0-255。混用会把
 * 「转到最左」变成「以最大速度向左转」——两者都不报错，但行为完全不同。</p>
 *
 * @author mqttsnet
 */
class PtzPositioningTest {

    @Test
    void positioningCommandsAreDeclaredInThePlatformModel() {
        // 模型里没有这两个取值的话，通用入口连命令名都解析不出来
        assertTrue(PtzCommandEnum.fromValue("ABSOLUTE_MOVE").isPresent());
        assertTrue(PtzCommandEnum.fromValue("RELATIVE_MOVE").isPresent());
    }

    @Test
    void gb28181ReportsPositioningAsUnsupported() {
        DeviceAccessProtocol gb = new DeviceAccessProtocol() {
            @Override
            public AccessProtocolEnum getProtocolType() {
                return AccessProtocolEnum.GB28181;
            }

            @Override
            public com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo startRealPlay(
                    String deviceIdentification, String channelIdentification) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stopRealPlay(String deviceIdentification, String channelIdentification) {
            }

            @Override
            public java.util.Optional<com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo>
            getStreamInfo(String deviceIdentification, String channelIdentification) {
                return java.util.Optional.empty();
            }

            @Override
            public com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo startPlayback(
                    String deviceIdentification, String channelIdentification,
                    java.time.LocalDateTime startTime, java.time.LocalDateTime endTime) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stopPlayback(String deviceIdentification, String channelIdentification) {
            }
        };

        UnsupportedOperationException absolute = assertThrows(UnsupportedOperationException.class,
                () -> gb.ptzAbsoluteMove("d", "c", 0.5, 0.5, 0.0, null));
        UnsupportedOperationException relative = assertThrows(UnsupportedOperationException.class,
                () -> gb.ptzRelativeMove("d", "c", 0.1, 0.1, 0.0, null));

        // 提示要带上协议名，否则排查时看不出是哪种设备不支持
        assertTrue(absolute.getMessage().contains("GB28181"), absolute.getMessage());
        assertTrue(relative.getMessage().contains("GB28181"), relative.getMessage());
    }

    @Test
    void positionFieldsAreSeparateFromSpeedFields() {
        // 字段名必须区分开：panPosition 是坐标，moveSpeed 是速度
        PtzControlSaveVO vo = PtzControlSaveVO.builder()
                .deviceIdentification("d").channelIdentification("c")
                .command("ABSOLUTE_MOVE")
                .panPosition(-1.0).tiltPosition(1.0).zoomPosition(0.0)
                .moveSpeed(128)
                .build();

        assertEquals(-1.0, vo.getPanPosition());
        assertEquals(128, vo.getMoveSpeed());
        // 坐标是 Double、速度是 Integer：类型上就拦住了互相赋值
        assertTrue(Arrays.stream(PtzControlSaveVO.class.getDeclaredFields())
                .filter(f -> f.getName().equals("panPosition"))
                .allMatch(f -> f.getType() == Double.class));
        assertTrue(Arrays.stream(PtzControlSaveVO.class.getDeclaredFields())
                .filter(f -> f.getName().equals("moveSpeed"))
                .allMatch(f -> f.getType() == Integer.class));
    }

    @Test
    void soapClientExposesBothPositioningOperations() throws Exception {
        // 只断言签名存在且形状正确：真实报文由对真设备的验证覆盖（16 的 CTL 组）
        assertEquals(void.class, OnvifSoapClient.class.getMethod("absoluteMove",
                String.class, String.class, String.class, String.class,
                double.class, double.class, double.class, Double.class).getReturnType());
        assertEquals(void.class, OnvifSoapClient.class.getMethod("relativeMove",
                String.class, String.class, String.class, String.class,
                double.class, double.class, double.class, Double.class).getReturnType());
    }

    @Test
    void genericEntryRejectsPartialCoordinates() throws Exception {
        // 通用入口的 VO 里坐标字段可空（别的命令不用它们），所以定位命令必须自己判空。
        // 缺一个轴就当 0 处理的话，用户只填了水平坐标，云台会顺带把垂直角度归零——
        // 设备照做、平台不报错，用户只看到画面莫名跳了一下。
        var method = Class.forName(
                        "com.mqttsnet.thinglinks.video.protocol.OnvifAccessProtocol")
                .getDeclaredMethod("requirePosition", Double.class, String.class);
        method.setAccessible(true);

        assertEquals(0.5, method.invoke(onvifStub(), 0.5, "水平坐标"));

        var failure = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> method.invoke(onvifStub(), null, "垂直坐标"));
        assertTrue(failure.getCause() instanceof UnsupportedOperationException);
        assertTrue(failure.getCause().getMessage().contains("垂直坐标"),
                "提示要指出缺的是哪个轴: " + failure.getCause().getMessage());
        assertTrue(failure.getCause().getMessage().contains("三个轴都必须给出"));
    }

    /** 只为反射调用私有判空方法，不需要任何依赖。 */
    private Object onvifStub() throws Exception {
        var type = Class.forName("com.mqttsnet.thinglinks.video.protocol.OnvifAccessProtocol");
        var ctor = type.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        return ctor.newInstance(new Object[ctor.getParameterCount()]);
    }
}
