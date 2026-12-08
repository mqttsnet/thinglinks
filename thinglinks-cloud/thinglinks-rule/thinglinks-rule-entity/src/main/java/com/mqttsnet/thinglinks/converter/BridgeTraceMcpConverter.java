package com.mqttsnet.thinglinks.converter;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.enumeration.bridge.BridgeDirectionEnum;
import com.mqttsnet.thinglinks.enumeration.bridge.BridgeMessageStatusEnum;
import com.mqttsnet.thinglinks.enumeration.bridge.BridgeTriggerSourceEnum;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionStepResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Description:
 * 数据桥接执行追踪 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>{@code extendParams}、{@code dataSourceId}、{@code subscriptionSourceId} 与 {@code remark}
 * 刻意不带出来：前者是内部扩展字段，中间两个是平台内部主键（模型拿到也没有工具能查），
 * 备注是运维文字。
 *
 * <p>状态类字段这里<b>不走字典回显而是按枚举翻译</b>：桥接的 status / direction / triggerSource
 * 都是字符串码（{@code "00"} / {@code "10"} / {@code "DEVICE_DATA"}），
 * 枚举就在同一模块里且是唯一事实来源，比多走一次字典查询更稳。
 *
 * <p>报文摘要按长度截断：一次桥接的源报文可能很长，几十条列在一起足以占满模型上下文，
 * 而定位「哪一步失败」看状态与 errorMsg 就够。截断时置 {@code summaryTruncated}，
 * 不让「看到的就是全部」这个误解成立。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class BridgeTraceMcpConverter {

    /** 单条摘要保留长度 */
    private static final int MAX_SUMMARY_LENGTH = 300;

    private BridgeTraceMcpConverter() {
    }

    /**
     * @param trace       追踪记录
     * @param includeStep 是否带出逐步骤明细。列表模式下不带——每条都展开会把上下文占满
     */
    public static BridgeTraceMcpResultVO toMcp(BridgeExecutionTraceResultVO trace, boolean includeStep) {
        if (trace == null) {
            return null;
        }
        String source = trace.getSourcePayloadSummary();
        String result = trace.getResultSummary();
        boolean truncated = tooLong(source) || tooLong(result);

        return BridgeTraceMcpResultVO.builder()
                .traceId(trace.getTraceId())
                .bridgeRuleId(trace.getBridgeRuleId())
                .deviceIdentification(trace.getDeviceIdentification())
                .productIdentification(trace.getProductIdentification())
                .topic(trace.getTopic())
                .status(trace.getStatus())
                .statusDesc(statusDesc(trace.getStatus()))
                .directionDesc(directionDesc(trace.getDirection()))
                .triggerSourceDesc(triggerSourceDesc(trace.getTriggerSource()))
                .actionType(trace.getActionType())
                .stepCount(trace.getStepCount())
                .totalLatencyMs(trace.getTotalLatencyMs())
                .startTime(trace.getStartTime())
                .endTime(trace.getEndTime())
                .errorMsg(trace.getErrorMsg())
                .sourcePayloadSummary(clip(source))
                .resultSummary(clip(result))
                .summaryTruncated(truncated)
                .steps(includeStep ? toSteps(trace.getSteps()) : null)
                .build();
    }

    private static List<BridgeTraceMcpResultVO.Step> toSteps(List<BridgeExecutionStepResultVO> steps) {
        return Optional.ofNullable(steps).orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .map(step -> BridgeTraceMcpResultVO.Step.builder()
                        .stepNo(step.getStepNo())
                        .stepType(step.getStepType())
                        .stepName(step.getStepName())
                        .statusDesc(statusDesc(step.getStatus()))
                        .latencyMs(step.getLatencyMs())
                        .errorMsg(step.getErrorMsg())
                        .startedAt(step.getStartedAt())
                        .build())
                .toList();
    }

    /**
     * 码值翻不出来时<b>回原始码而不是 null</b>：新增了枚举值但这里没同步时，
     * 模型至少还能看到 {@code "04"} 这样的原码去反问，而不是以为这条记录没有状态。
     */
    private static String statusDesc(String status) {
        return StrUtil.isBlank(status) ? null
                : BridgeMessageStatusEnum.fromValue(status).map(BridgeMessageStatusEnum::getDesc).orElse(status);
    }

    private static String directionDesc(String direction) {
        return StrUtil.isBlank(direction) ? null
                : BridgeDirectionEnum.fromValue(direction).map(BridgeDirectionEnum::getDesc).orElse(direction);
    }

    private static String triggerSourceDesc(String triggerSource) {
        return StrUtil.isBlank(triggerSource) ? null
                : BridgeTriggerSourceEnum.fromValue(triggerSource)
                        .map(BridgeTriggerSourceEnum::getDesc).orElse(triggerSource);
    }

    private static boolean tooLong(String text) {
        return text != null && text.length() > MAX_SUMMARY_LENGTH;
    }

    private static String clip(String text) {
        return tooLong(text) ? StrUtil.subPre(text, MAX_SUMMARY_LENGTH) : text;
    }
}
