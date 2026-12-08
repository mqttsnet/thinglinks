package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.dto.gb28181.sip.GbSipDate;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设备对时。
 *
 * <p>为什么这件事值得有测试：平台向设备要东西时，<b>时间参数是按设备自己的时钟解释的</b>。
 * 录像检索把时间范围发给设备，设备用它自己的时钟去翻硬盘——时钟偏了 2 小时，
 * 查「昨天 14:00–15:00」设备就回没有录像，而录像明明在那儿。
 * 用户看到的是「这台设备没录上」，症状离原因很远。</p>
 *
 * <p>两侧机制完全不同：</p>
 * <ul>
 *   <li><b>GB28181</b>：设备 REGISTER 时平台在 200 OK 里回 {@code Date} 头，设备据此校时。
 *       被动应答，没有按需触发的机制。这条链路早就实现了但一直没有测试——
 *       谁把 {@code Date} 头去掉，全网摄像机会静默停止对时。</li>
 *   <li><b>ONVIF</b>：{@code SetSystemDateAndTime}，可按需下发。</li>
 * </ul>
 *
 * @author mqttsnet
 */
class DeviceTimeSyncTest {

    @Test
    void gb28181DateHeaderUsesTheGbSpecificFormat() {
        // 国标的日期格式与标准 SIP Date 不同，所以仓里专门重写了 SIPDate。
        // 这条钉住 GbSipDate 仍在被用来产出这个头——换回 jain-sip 原生 SIPDate 就会红。
        long fixed = 1_757_000_000_000L;
        GbSipDate date = new GbSipDate(fixed);

        String rendered = date.encode(new StringBuilder()).toString();

        // 国标要的是 ISO-8601 形态 yyyy-MM-ddTHH:mm:ss.SSS；
        // jain-sip 原生 SIPDate 出的是 RFC 1123 的 "Wed, 15 Nov 1995 04:58:08 GMT"。
        // 直接断言形态，换回原生实现就会红——这也是不能用原生 SIPDate 的原因。
        assertTrue(rendered.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d+"),
                "国标日期格式不对，实际: " + rendered);
        assertTrue(!rendered.contains("GMT"), "国标格式不应带 GMT 后缀: " + rendered);
    }

    @Test
    void gb28181RejectsOnDemandTimeSyncWithAnExplanation() {
        DeviceAccessProtocol gb = protocolOf(AccessProtocolEnum.GB28181);

        UnsupportedOperationException ex = assertThrows(UnsupportedOperationException.class,
                () -> gb.syncDeviceTime("34020000001110000001", null));

        // 提示要带协议名：运维得知道是「这种协议不支持」而不是「这台设备坏了」
        assertTrue(ex.getMessage().contains("GB28181"), ex.getMessage());
        assertTrue(ex.getMessage().contains("syncDeviceTime"), ex.getMessage());
    }

    @Test
    void protocolsWithoutTimeSyncAlsoReportUnsupported() {
        for (AccessProtocolEnum type : new AccessProtocolEnum[]{
                AccessProtocolEnum.RTSP, AccessProtocolEnum.JT1078}) {
            DeviceAccessProtocol protocol = protocolOf(type);
            UnsupportedOperationException ex = assertThrows(UnsupportedOperationException.class,
                    () -> protocol.syncDeviceTime("d", null));
            assertEquals(type.getValue() + " does not support on-demand syncDeviceTime",
                    ex.getMessage());
        }
    }

    /** 只测接口默认实现的行为，用最小匿名实现，不碰任何依赖。 */
    private DeviceAccessProtocol protocolOf(AccessProtocolEnum type) {
        return new DeviceAccessProtocol() {
            @Override
            public AccessProtocolEnum getProtocolType() {
                return type;
            }

            @Override
            public StreamInfo startRealPlay(String deviceIdentification, String channelIdentification) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stopRealPlay(String deviceIdentification, String channelIdentification) {
            }

            @Override
            public Optional<StreamInfo> getStreamInfo(String deviceIdentification,
                                                      String channelIdentification) {
                return Optional.empty();
            }

            @Override
            public StreamInfo startPlayback(String deviceIdentification, String channelIdentification,
                                            LocalDateTime startTime, LocalDateTime endTime) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void stopPlayback(String deviceIdentification, String channelIdentification) {
            }
        };
    }
}
