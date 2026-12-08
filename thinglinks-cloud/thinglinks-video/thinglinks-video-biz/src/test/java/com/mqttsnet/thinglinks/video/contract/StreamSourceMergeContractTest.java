package com.mqttsnet.thinglinks.video.contract;

import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拉流源合并语义。
 *
 * <p>回放模板留空是「这台设备不支持从设备起播」的正常取值，不是「没填就别改」，
 * 所以它和同一结构里的其他字段判空规则不同。两条语义都钉在这里，
 * 避免后来者顺手把它们「统一」成一种写法。
 */
@DisplayName("拉流源配置的合并语义")
class StreamSourceMergeContractTest {

    private static final String TEMPLATE =
            "rtsp://192.168.1.108:554/playback?starttime={startTime}&endtime={endTime}";

    @Test
    @DisplayName("显式传空串清掉回放模板，用户关得掉设备侧回放")
    void blankTemplateClearsDeviceSidePlayback() {
        VideoDeviceProtocolConfig stored = storedWithTemplate();

        stored.merge(patch(source -> {
            source.setPlaybackUrlTemplate("");
            source.setPlaybackTimeFormat("");
        }));

        assertEquals("", stored.getStreamSource().getPlaybackUrlTemplate());
        assertEquals("", stored.getStreamSource().getPlaybackTimeFormat());
    }

    @Test
    @DisplayName("字段缺席仍表示不改动，只 set 部分字段的调用方不会误清模板")
    void absentTemplateKeepsStoredValue() {
        VideoDeviceProtocolConfig stored = storedWithTemplate();

        stored.merge(patch(source -> source.setUrl("rtsp://192.168.1.108:554/live")));

        assertEquals(TEMPLATE, stored.getStreamSource().getPlaybackUrlTemplate());
        assertEquals("rtsp://192.168.1.108:554/live", stored.getStreamSource().getUrl());
    }

    @Test
    @DisplayName("其余字段保持「空白即跳过」，不被回放模板的新规则带偏")
    void blankValuesStillSkipTheOtherFields() {
        VideoDeviceProtocolConfig stored = storedWithTemplate();

        stored.merge(patch(source -> {
            source.setUrl("");
            source.setStreamPath("   ");
            source.setRtpType("");
        }));

        assertEquals("rtsp://192.168.1.108:554/h264", stored.getStreamSource().getUrl());
        assertEquals("/h264", stored.getStreamSource().getStreamPath());
        assertEquals("0", stored.getStreamSource().getRtpType());
    }

    @Test
    @DisplayName("原来没有拉流源节点时，回放模板也能被建出来")
    void templateLandsOnAFreshlyCreatedStreamSource() {
        VideoDeviceProtocolConfig stored = new VideoDeviceProtocolConfig();

        stored.merge(patch(source -> source.setPlaybackUrlTemplate(TEMPLATE)));

        assertTrue(stored.getStreamSource() != null);
        assertEquals(TEMPLATE, stored.getStreamSource().getPlaybackUrlTemplate());
    }

    private static VideoDeviceProtocolConfig storedWithTemplate() {
        VideoDeviceProtocolConfig.StreamSource source = new VideoDeviceProtocolConfig.StreamSource();
        source.setUrl("rtsp://192.168.1.108:554/h264");
        source.setStreamPath("/h264");
        source.setRtpType("0");
        source.setPlaybackUrlTemplate(TEMPLATE);
        source.setPlaybackTimeFormat("yyyyMMdd'T'HHmmss'Z'");
        return VideoDeviceProtocolConfig.builder().streamSource(source).build();
    }

    private static VideoDeviceProtocolConfig patch(
            java.util.function.Consumer<VideoDeviceProtocolConfig.StreamSource> customizer) {
        VideoDeviceProtocolConfig.StreamSource source = new VideoDeviceProtocolConfig.StreamSource();
        customizer.accept(source);
        return VideoDeviceProtocolConfig.builder().streamSource(source).build();
    }
}
