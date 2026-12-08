package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.service.stream.RtspSourceUrlBuilder;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * RTSP 拉流地址的拼装规则。
 *
 * <p>这份规则现在有两个调用方——点播拿它去起代理，周期探活拿它去探。
 * 规则一旦漂移，表现就是「能播的设备被探成离线」这类最难查的自相矛盾，
 * 所以把它单独钉住。
 */
class RtspSourceUrlBuilderTest {

    private final RtspSourceUrlBuilder builder = new RtspSourceUrlBuilder();

    /** 填了整串 URL 就直接用，下面的拼装字段一律忽略。 */
    @Test
    void fullUrlWins() {
        VideoDeviceResultVO device = device("10.0.0.9", 8554, null);
        VideoDeviceProtocolConfig config = new VideoDeviceProtocolConfig();
        VideoDeviceProtocolConfig.StreamSource src = new VideoDeviceProtocolConfig.StreamSource();
        src.setUrl("  rtsp://admin:pass@192.168.1.108:554/h264/ch1/main/av_stream  ");
        config.setStreamSource(src);
        device.setProtocolConfig(config);

        assertEquals("rtsp://admin:pass@192.168.1.108:554/h264/ch1/main/av_stream",
                builder.build(device), "整串 URL 优先，且要去掉首尾空白");
    }

    /** 没填 URL 就按 host/port/streamPath 拼，端口缺省 554。 */
    @Test
    void fallsBackToHostPortAndPath() {
        VideoDeviceResultVO device = device("192.168.1.20", null, null);
        assertEquals("rtsp://192.168.1.20:554/", builder.build(device));
    }

    /** streamPath 没写前导斜杠也要能拼对。 */
    @Test
    void streamPathIsNormalised() {
        VideoDeviceResultVO device = device("192.168.1.20", 8554, "cam/realmonitor");
        assertEquals("rtsp://192.168.1.20:8554/cam/realmonitor", builder.build(device));
    }

    /** 用户名来自 streamSource，口令来自设备的 auth_secret。 */
    @Test
    void credentialsComeFromStreamSourceAndAuthSecret() {
        VideoDeviceResultVO device = device("192.168.1.20", 554, "/live");
        device.setAuthSecret("s3cret");
        device.getProtocolConfig().getStreamSource().setUsername("admin");

        assertEquals("rtsp://admin:s3cret@192.168.1.20:554/live", builder.build(device));
    }

    /** 没有主机名就拼不出地址，返回 null 让调用方自己决定怎么报。 */
    @Test
    void missingHostYieldsNull() {
        assertNull(builder.build(device(null, 554, "/live")));
        assertNull(builder.build(null));
    }

    private static VideoDeviceResultVO device(String host, Integer port, String streamPath) {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification("RTSP_VERIFY_001");
        device.setHost(host);
        device.setPort(port);
        VideoDeviceProtocolConfig config = new VideoDeviceProtocolConfig();
        VideoDeviceProtocolConfig.StreamSource src = new VideoDeviceProtocolConfig.StreamSource();
        src.setStreamPath(streamPath);
        config.setStreamSource(src);
        device.setProtocolConfig(config);
        return device;
    }
}
