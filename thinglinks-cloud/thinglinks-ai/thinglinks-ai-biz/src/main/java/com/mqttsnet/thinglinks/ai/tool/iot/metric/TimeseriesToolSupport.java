package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.DateUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * 时序类工具共用的入参转换。
 *
 * <p>三个工具（时序、区间统计、横向对比）对时间格式与编码清单的处理必须完全一致：
 * 一旦某个工具单独放宽或收紧，同一句话在不同工具上就会一个成功一个报格式错，
 * 而模型看不出这是工具差异，只会认为数据有问题。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
final class TimeseriesToolSupport {

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern(DateUtils.DEFAULT_DATE_TIME_FORMAT);

    private TimeseriesToolSupport() {
    }

    /**
     * 模型给清单的形态不稳定：可能是 "a,b"，也可能是 "a, b" 或 "a、b"。
     * 分隔符宽松一点，比让它因为一个顿号收到「没有这个属性」强
     */
    static List<String> splitCodes(String codes) {
        if (StrUtil.isBlank(codes)) {
            return List.of();
        }
        return Arrays.stream(codes.split("[,，、\\s]+"))
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .distinct()
                .toList();
    }

    static LocalDateTime parseTime(String text, String label) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim(), TIME_FORMAT);
        } catch (DateTimeParseException e) {
            throw BizException.wrap(label + "「" + text + "」格式不对，应为 "
                    + DateUtils.DEFAULT_DATE_TIME_FORMAT + "，例如 2026-08-16 10:00:00");
        }
    }

    /** 下游收的是 19 位纳秒时间戳 */
    static Long toEpochNanos(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        var instant = time.atZone(ZoneId.systemDefault()).toInstant();
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }
}
