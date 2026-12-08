package com.mqttsnet.thinglinks.video.record.common;

/**
 * Plan-level aggregate for one record schedule invocation.
 *
 * <p>{@code succeeded} 只统计本轮真的改动了录像状态的计划（开始或停止成功）。
 * {@code skipped} 表示本轮未执行状态变更：锁竞争、已经处于目标状态，以及按既有策略
 * 因缺绑定、节点、app/stream、执行通道或未拉起流而跳过的计划。
 * {@code failed} 表示执行异常，或设备/ZLM 的开始、停止操作未成功。
 * 跳过数不能用于推断是否正在录像；本结果统计的是调度操作，不是录像文件产出。
 */
public record RecordScheduleResult(int processed, int succeeded, int skipped, int failed) {

    public RecordScheduleResult {
        if (processed < 0 || succeeded < 0 || skipped < 0 || failed < 0
                || processed != succeeded + skipped + failed) {
            throw new IllegalArgumentException("invalid record schedule counts");
        }
    }
}
