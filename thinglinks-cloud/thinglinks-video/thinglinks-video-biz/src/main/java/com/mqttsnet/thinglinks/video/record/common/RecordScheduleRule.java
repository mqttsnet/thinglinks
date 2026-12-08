package com.mqttsnet.thinglinks.video.record.common;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.scheduling.support.CronExpression;

/**
 * Description:
 * 录像计划调度规则（{@code video_record_plan.schedule_rule}）的解析与窗口判定。
 *
 * <p>规则是一段 JSON，支持三种类型：
 * <ul>
 *   <li>{@code {"type":"always"}}：7×24 全天录制；规则为空时同样按全天处理</li>
 *   <li>{@code {"type":"weekly","days":[1,2,3,4,5],"startTime":"08:00:00","endTime":"18:00:00"}}：
 *       在选中的星期（1=周一 … 7=周日）按时段录制；结束时间早于开始时间表示跨天，两个时间都不填表示全天</li>
 *   <li>{@code {"type":"cron","cron":"0 0 8 * * ?","duration":36000}}：cron 每触发一次，从触发时刻起录制
 *       {@code duration} 秒；cron 为六段格式（秒 分 时 日 月 周）</li>
 * </ul>
 *
 * <p>保存计划时用 {@link #validate(String)} 把写错的规则挡在入口；{@link #isInWindow} 对无效规则同样抛异常，
 * 由调用方决定兜底行为。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-14
 */
public final class RecordScheduleRule {

    private static final String TYPE_ALWAYS = "always";
    private static final String TYPE_WEEKLY = "weekly";
    private static final String TYPE_CRON = "cron";

    private RecordScheduleRule() {
    }

    /**
     * 校验规则能否被调度识别。
     *
     * @param scheduleRule 规则 JSON，允许为空
     * @throws IllegalArgumentException 规则无法识别，消息说明原因
     */
    public static void validate(String scheduleRule) {
        parse(scheduleRule);
    }

    /**
     * 判断给定时刻是否落在规则的录制窗口内。
     *
     * @param scheduleRule 规则 JSON，为空表示全天
     * @param now          判定时刻
     * @return 在窗口内返回 true
     * @throws IllegalArgumentException 规则无法识别，消息说明原因
     */
    public static boolean isInWindow(String scheduleRule, LocalDateTime now) {
        return parse(scheduleRule).contains(now);
    }

    private static Window parse(String scheduleRule) {
        if (StrUtil.isBlank(scheduleRule)) {
            return now -> true;
        }
        JSONObject rule;
        try {
            rule = JSON.parseObject(scheduleRule);
        } catch (RuntimeException malformed) {
            throw new IllegalArgumentException("调度规则不是合法的 JSON 对象");
        }
        if (rule == null) {
            throw new IllegalArgumentException("调度规则不是合法的 JSON 对象");
        }
        String type = rule.getString("type");
        if (TYPE_ALWAYS.equals(type)) {
            return now -> true;
        }
        if (TYPE_WEEKLY.equals(type)) {
            return parseWeekly(rule);
        }
        if (TYPE_CRON.equals(type)) {
            return parseCron(rule);
        }
        throw new IllegalArgumentException("不支持的调度类型: " + type);
    }

    private static Window parseWeekly(JSONObject rule) {
        JSONArray days = rule.getJSONArray("days");
        if (days == null || days.isEmpty()) {
            throw new IllegalArgumentException("按周规则至少要选一天");
        }
        boolean[] recordingDays = new boolean[8];
        for (int i = 0; i < days.size(); i++) {
            recordingDays[parseDay(days, i)] = true;
        }
        String startText = rule.getString("startTime");
        String endText = rule.getString("endTime");
        if (StrUtil.isBlank(startText) != StrUtil.isBlank(endText)) {
            throw new IllegalArgumentException("按周规则的开始时间与结束时间要么都填，要么都不填");
        }
        if (StrUtil.isBlank(startText)) {
            return now -> recordingDays[now.getDayOfWeek().getValue()];
        }
        LocalTime start = parseTime(startText);
        LocalTime end = parseTime(endText);
        return now -> recordingDays[now.getDayOfWeek().getValue()]
                && withinDailyWindow(now.toLocalTime(), start, end);
    }

    private static int parseDay(JSONArray days, int index) {
        Integer day;
        try {
            day = days.getInteger(index);
        } catch (RuntimeException notNumber) {
            day = null;
        }
        if (day == null || day < 1 || day > 7) {
            throw new IllegalArgumentException("按周规则的星期取值必须是 1~7: " + days.get(index));
        }
        return day;
    }

    private static LocalTime parseTime(String text) {
        try {
            return LocalTime.parse(text);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("时间格式必须是 HH:mm:ss: " + text);
        }
    }

    private static boolean withinDailyWindow(LocalTime now, LocalTime start, LocalTime end) {
        if (end.isAfter(start)) {
            return !now.isBefore(start) && !now.isAfter(end);
        }
        // 结束时间不晚于开始时间表示跨天，如 22:00 → 06:00
        return !now.isBefore(start) || !now.isAfter(end);
    }

    private static Window parseCron(JSONObject rule) {
        String expression = rule.getString("cron");
        if (StrUtil.isBlank(expression) || !CronExpression.isValidExpression(expression)) {
            throw new IllegalArgumentException("cron 表达式无效（六段格式：秒 分 时 日 月 周）: " + expression);
        }
        long durationSeconds = parseDuration(rule);
        CronExpression cron = CronExpression.parse(expression);
        // 从 now 往前推一个录制时长，其后的第一次触发若不晚于 now，now 就落在这次触发的录制时长内
        return now -> {
            LocalDateTime fire = cron.next(now.minusSeconds(durationSeconds));
            return fire != null && !fire.isAfter(now);
        };
    }

    private static long parseDuration(JSONObject rule) {
        Long duration;
        try {
            duration = rule.getLong("duration");
        } catch (RuntimeException notNumber) {
            duration = null;
        }
        if (duration == null || duration <= 0) {
            throw new IllegalArgumentException("cron 规则必须带正整数的录制时长 duration（秒）");
        }
        return duration;
    }

    @FunctionalInterface
    private interface Window {

        boolean contains(LocalDateTime now);
    }
}
