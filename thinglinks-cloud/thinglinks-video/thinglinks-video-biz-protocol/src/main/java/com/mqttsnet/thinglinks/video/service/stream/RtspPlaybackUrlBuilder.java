package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * <p>
 * 拉流类设备的回放地址构造。
 * <p>通用 RTSP 没有「设备端录像」这个标准概念，各家把时间放进 URL 的写法也不一样
 * （海康 {@code ?starttime=&endtime=}、大华 {@code /cam/playback?...}）。
 * 所以这里不猜厂商，只认设备上配的模板：配了就支持回放，没配就是不支持——
 * 与其猜一个多半拼错的地址让用户对着黑屏排查，不如如实说这台设备没有这个能力。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@Slf4j
@Component
public class RtspPlaybackUrlBuilder {

    /** 未指定时的时间格式：ISO8601 基本格式的 UTC，海康一系用的就是这个。 */
    private static final String DEFAULT_TIME_FORMAT = "yyyyMMdd'T'HHmmss'Z'";

    private static final String PLACEHOLDER_START = "{startTime}";
    private static final String PLACEHOLDER_END = "{endTime}";

    /**
     * 设备是否配了回放地址模板。
     *
     * @param device 设备
     * @return 配了返回 true
     */
    public boolean isSupported(VideoDeviceResultVO device) {
        return StrUtil.isNotBlank(template(device));
    }

    /**
     * 按时间段渲染回放地址。
     *
     * @param device    设备
     * @param startTime 起始时间
     * @param endTime   结束时间
     * @return 回放地址
     */
    public String build(VideoDeviceResultVO device, LocalDateTime startTime, LocalDateTime endTime) {
        String template = template(device);
        if (StrUtil.isBlank(template)) {
            throw BizException.wrap("设备未配置回放地址模板，无法从设备起播: "
                    + device.getDeviceIdentification());
        }
        if (!template.contains(PLACEHOLDER_START)) {
            // 模板里没有起始时间占位，渲染出来是个固定地址，放出去只会一直播同一段，
            // 让用户以为时间选择没生效，不如当场说清楚
            throw BizException.wrap("回放地址模板缺少 " + PLACEHOLDER_START + " 占位符: "
                    + device.getDeviceIdentification());
        }
        DateTimeFormatter formatter = formatter(device);
        return template
                .replace(PLACEHOLDER_START, formatter.format(startTime.atZone(ZoneId.systemDefault())))
                .replace(PLACEHOLDER_END, formatter.format(endTime.atZone(ZoneId.systemDefault())));
    }

    /**
     * 取设备上配的模板。
     *
     * @param device 设备
     * @return 模板，未配置返回 null
     */
    private String template(VideoDeviceResultVO device) {
        return Optional.ofNullable(device)
                .map(VideoDeviceResultVO::getProtocolConfig)
                .map(VideoDeviceProtocolConfig::getStreamSource)
                .map(VideoDeviceProtocolConfig.StreamSource::getPlaybackUrlTemplate)
                .filter(StrUtil::isNotBlank)
                .orElse(null);
    }

    /**
     * 取时间格式。格式写错时按默认值继续，并留一条告警——
     * 因为一个写错的格式串会让整台设备的回放都起不来，而默认值至少对海康一系是对的。
     *
     * @param device 设备
     * @return 时间格式
     */
    private DateTimeFormatter formatter(VideoDeviceResultVO device) {
        String pattern = Optional.ofNullable(device.getProtocolConfig())
                .map(VideoDeviceProtocolConfig::getStreamSource)
                .map(VideoDeviceProtocolConfig.StreamSource::getPlaybackTimeFormat)
                .filter(StrUtil::isNotBlank)
                .orElse(DEFAULT_TIME_FORMAT);
        try {
            return DateTimeFormatter.ofPattern(pattern).withZone(ZoneOffset.UTC);
        } catch (IllegalArgumentException e) {
            log.warn("[回放地址] 时间格式非法，回退默认值: device={}, pattern={}, error={}",
                    device.getDeviceIdentification(), pattern, e.getMessage());
            return DateTimeFormatter.ofPattern(DEFAULT_TIME_FORMAT).withZone(ZoneOffset.UTC);
        }
    }
}
