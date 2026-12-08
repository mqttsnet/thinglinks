package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlaybackUrlBuilder;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * <p>
 * 拉流类设备的回放地址构造。
 * 通用 RTSP 没有设备端录像的标准写法，这里只认设备上配的模板——
 * 猜一个厂商格式拼出来的地址多半是错的，用户只会对着黑屏排查。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@DisplayName("RTSP 回放地址模板")
class RtspPlaybackUrlBuilderTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 9, 8, 16, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 9, 8, 18, 30);

    private final RtspPlaybackUrlBuilder builder = new RtspPlaybackUrlBuilder();

    private VideoDeviceResultVO device(String template, String format) {
        VideoDeviceProtocolConfig.StreamSource source = VideoDeviceProtocolConfig.StreamSource.builder()
                .playbackUrlTemplate(template)
                .playbackTimeFormat(format)
                .build();
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification("RTSP_192.0.2.65_554");
        device.setProtocolConfig(VideoDeviceProtocolConfig.builder().streamSource(source).build());
        return device;
    }

    /** 按默认格式把本地时间换算成设备地址里的 UTC 字面量，避免测试写死时区。 */
    private String utc(LocalDateTime local) {
        return DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
                .format(local.atZone(ZoneId.systemDefault()));
    }

    @Test
    @DisplayName("按模板渲染起止时间，默认用 UTC")
    void shouldRenderTemplateWithUtcTimes() {
        String url = builder.build(device(
                "rtsp://192.0.2.65:554/Streaming/tracks/101?starttime={startTime}&endtime={endTime}", null),
                START, END);

        assertThat(url).isEqualTo("rtsp://192.0.2.65:554/Streaming/tracks/101?starttime="
                + utc(START) + "&endtime=" + utc(END));
    }

    @Test
    @DisplayName("没配模板就是不支持，不猜厂商格式")
    void shouldTreatMissingTemplateAsUnsupported() {
        assertThat(builder.isSupported(device(null, null))).isFalse();
        assertThat(builder.isSupported(device("rtsp://x/{startTime}", null))).isTrue();

        assertThatThrownBy(() -> builder.build(device(null, null), START, END))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未配置回放地址模板");
    }

    @Test
    @DisplayName("模板漏了起始时间占位符要当场报错，而不是一直播同一段")
    void shouldRejectTemplateWithoutStartPlaceholder() {
        assertThatThrownBy(() -> builder.build(
                device("rtsp://192.0.2.65:554/playback?end={endTime}", null), START, END))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("{startTime}");
    }

    @Test
    @DisplayName("时间格式写错时回退默认值，不能让整台设备的回放都起不来")
    void shouldFallBackWhenTimeFormatIsInvalid() {
        String url = builder.build(device("rtsp://x/p?s={startTime}", "不是-合法-格式-QQQQQQ"), START, END);

        assertThat(url).isEqualTo("rtsp://x/p?s=" + utc(START));
    }

    @Test
    @DisplayName("支持自定义时间格式")
    void shouldHonourCustomTimeFormat() {
        String url = builder.build(
                device("rtsp://x/p?s={startTime}", "yyyy-MM-dd HH:mm:ss"), START, END);

        assertThat(url).isEqualTo("rtsp://x/p?s=" + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneOffset.UTC).format(START.atZone(ZoneId.systemDefault())));
    }
}
