package com.mqttsnet.thinglinks.video.record.common;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 录像计划调度规则的窗口判定与保存校验。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-14
 */
class RecordScheduleRuleTest {

    /** 2026-09-14 是周一。 */
    private static final LocalDateTime MONDAY_0900 = LocalDateTime.of(2026, 9, 14, 9, 0, 0);

    @Test
    void blankRuleRecordsAllDay() {
        assertTrue(RecordScheduleRule.isInWindow(null, MONDAY_0900));
        assertTrue(RecordScheduleRule.isInWindow("  ", MONDAY_0900));
    }

    @Test
    void alwaysRecordsAllDay() {
        assertTrue(RecordScheduleRule.isInWindow("{\"type\":\"always\"}", MONDAY_0900.withHour(3)));
    }

    @Test
    void weeklyRecordsOnSelectedDaysWithinTheTimeRange() {
        String rule = "{\"type\":\"weekly\",\"days\":[1,2,3,4,5],\"startTime\":\"08:00:00\",\"endTime\":\"18:00:00\"}";

        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(19)));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.minusDays(1)));
    }

    @Test
    void weeklyWithoutTimesRecordsTheWholeSelectedDay() {
        String rule = "{\"type\":\"weekly\",\"days\":[1]}";

        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(0)));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.plusDays(1)));
    }

    @Test
    void weeklyRangeEndingBeforeItStartsCrossesMidnight() {
        String rule = "{\"type\":\"weekly\",\"days\":[1],\"startTime\":\"22:00:00\",\"endTime\":\"06:00:00\"}";

        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(23)));
        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(5)));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(12)));
    }

    @Test
    void cronRecordsForTheDurationAfterEachFire() {
        // 每天 08:00 触发，录两小时
        String rule = "{\"type\":\"cron\",\"cron\":\"0 0 8 * * ?\",\"duration\":7200}";

        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(8)));
        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(10)));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(7)));
    }

    @Test
    void cronWindowStartedBeforeMidnightStillCoversTheNextDay() {
        String rule = "{\"type\":\"cron\",\"cron\":\"0 0 23 * * ?\",\"duration\":7200}";

        assertTrue(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(0).withMinute(30)));
        assertFalse(RecordScheduleRule.isInWindow(rule, MONDAY_0900.withHour(1).withMinute(30)));
    }

    @Test
    void rulesTheSchedulerCannotUnderstandAreRejected() {
        assertInvalid("not json");
        assertInvalid("{\"type\":\"monthly\"}");
        assertInvalid("{\"days\":[1]}");
        assertInvalid("{\"type\":\"weekly\",\"days\":[]}");
        assertInvalid("{\"type\":\"weekly\",\"days\":[8]}");
        assertInvalid("{\"type\":\"weekly\",\"days\":[1],\"startTime\":\"08:00:00\"}");
        assertInvalid("{\"type\":\"weekly\",\"days\":[1],\"startTime\":\"8点\",\"endTime\":\"18:00:00\"}");
        assertInvalid("{\"type\":\"cron\",\"cron\":\"0 0 8 * * ?\"}");
        assertInvalid("{\"type\":\"cron\",\"cron\":\"0 0 8 * * ?\",\"duration\":0}");
        assertInvalid("{\"type\":\"cron\",\"cron\":\"every day\",\"duration\":60}");
    }

    private static void assertInvalid(String rule) {
        assertThrows(IllegalArgumentException.class, () -> RecordScheduleRule.validate(rule));
        assertThrows(IllegalArgumentException.class, () -> RecordScheduleRule.isInWindow(rule, MONDAY_0900));
    }
}
