package com.mqttsnet.thinglinks.video.service.stream.talk;

/**
 * Description:
 * 通知设备开始对讲的结果。
 *
 * <p>三态而不是布尔：「不确定」是真实存在的一种情况——UDP 发出去了但没有回执，
 * 设备可能收到了也可能没有。把它并进失败会导致重复通知，并进成功会让会话卡在等待里，
 * 所以必须让上层能区分：确定没发出去就立刻失败，不确定则保留会话交给恢复任务定责。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public enum TalkNotifyOutcome {

    /** 已确认送达设备。 */
    SENT,

    /** 确定没有发出去，可以立刻判失败。 */
    DEFINITELY_NOT_SENT,

    /** 发送结果不确定，保留会话等待恢复任务定责。 */
    UNKNOWN
}
