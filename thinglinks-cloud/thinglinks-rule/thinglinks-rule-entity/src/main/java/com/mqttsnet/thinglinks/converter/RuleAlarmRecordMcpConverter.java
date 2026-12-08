package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmDetailsResultVO;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordResultVO;


/**
 * Description:
 * 告警记录 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code appId} 与 {@code alarmChannelIds}（告警通道，含收件人配置的外键）刻意不返回：
 * 前者是内部应用标识，后者顺着能牵出手机号与邮箱，都不是回答「为什么告警」需要的东西。
 *
 * <p>{@code handledStatusDesc} 回显前装的是状态编码字符串，由 {@code @Echo} 就地替换成字典名称；
 * 不用枚举的 desc，那是英文的 Pending / Resolved，与控制台上的中文标签对不上。
 *
 * <p>{@code contentData} 原样带出。它是模板渲染出的自由文本，是这条记录里唯一可能含设备信息的地方——
 * 但<b>本转换器不从中解析任何结构化字段</b>，理由见 {@link RuleAlarmRecordMcpResultVO} 的类注释。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class RuleAlarmRecordMcpConverter {

    private RuleAlarmRecordMcpConverter() {
    }

    public static RuleAlarmRecordMcpResultVO toMcp(RuleAlarmRecordResultVO record) {
        if (record == null) {
            return null;
        }
        RuleAlarmDetailsResultVO alarm = record.getRuleAlarmDetailsResultVO();
        return RuleAlarmRecordMcpResultVO.builder()
                .occurredTime(record.getOccurredTime())
                .alarmIdentification(record.getAlarmIdentification())
                .alarmName(alarm == null ? null : alarm.getAlarmName())
                .alarmScene(alarm == null ? null : alarm.getAlarmScene())
                .alarmLevel(alarm == null || alarm.getLevel() == null ? null : String.valueOf(alarm.getLevel()))
                .handledStatus(record.getHandledStatus())
                .handledStatusDesc(record.getHandledStatus() == null ? null : String.valueOf(record.getHandledStatus()))
                .handledTime(record.getHandledTime())
                .handlingNotes(record.getHandlingNotes())
                .resolvedTime(record.getResolvedTime())
                .resolutionNotes(record.getResolutionNotes())
                .contentData(record.getContentData())
                .build();
    }

}
