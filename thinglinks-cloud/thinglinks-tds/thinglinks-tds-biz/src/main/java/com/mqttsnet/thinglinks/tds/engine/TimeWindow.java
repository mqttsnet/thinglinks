package com.mqttsnet.thinglinks.tds.engine;

/**
 * 查询时间窗，纳秒时间戳。两端皆空表示不限时间窗——设备影子走的就是这一分支。
 *
 * @author mqttsnet
 */
public record TimeWindow(Long startTime, Long endTime) {

    /** 只给一端在业务上没有意义，守卫层已挡住，故只认两端俱全。 */
    public boolean bounded() {
        return startTime != null && endTime != null;
    }

    public static TimeWindow unbounded() {
        return new TimeWindow(null, null);
    }

    public static TimeWindow of(Long startTime, Long endTime) {
        return new TimeWindow(startTime, endTime);
    }
}
