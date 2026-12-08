package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.BridgeTracesResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 数据桥接执行追踪。取数走 {@link RuleOpenInnerFacade#listBridgeTracesByNorthbound}，
 * 底层为 {@code /inner/ruleOpen}。
 *
 * <p>回答「设备数据为什么没转发出去」。<b>这是全套工具里唯一一条有完整失败态的执行链路</b>
 * （成功/失败/部分成功/死信），与 {@code get_rule_trigger_stats} 的「平台没有失败态」正好相反，
 * 两处口径不能互相套用。
 *
 * <p>两种模式：给了 {@code traceId} 就是单条明细（带逐步骤），否则是按时间倒序的清单。
 * 诊断路径是先用清单找到出问题的那一次，再用它的 traceId 回来看卡在哪一步。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BridgeTraceTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final RuleOpenInnerFacade ruleOpenInnerFacade;

    /**
     * @param traceId              追踪ID，可空；给了就返回单条逐步骤明细
     * @param deviceIdentification 设备标识，可空
     * @param status               整体状态码，可空
     * @param startTime            起始时间 {@code yyyy-MM-dd HH:mm:ss}，可空
     * @param endTime              结束时间 {@code yyyy-MM-dd HH:mm:ss}，可空
     * @param limit                返回条数上限，可空
     */
    public BridgeTracesResultVO listBridgeTraces(String traceId, String deviceIdentification, String status,
                                                 String startTime, String endTime, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        boolean detailMode = StrUtil.isNotBlank(traceId);
        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<BridgeTraceMcpResultVO>> result = ruleOpenInnerFacade.listBridgeTracesByNorthbound(
                traceId, deviceIdentification, status, startTime, endTime, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("规则服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询数据桥接追踪失败，请稍后重试"));
        }
        List<BridgeTraceMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 单条明细模式下游只回一条，不存在截断
        boolean truncated = !detailMode && source.size() > normalizedLimit;
        List<BridgeTraceMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<BridgeTracesResultVO.Trace> traces = kept.stream()
                .filter(Objects::nonNull)
                .map(BridgeTraceTool::toTrace)
                .toList();

        log.info("[ai-mcp] listBridgeTraces tenantId={} traceId={} deviceIdentification={} status={} traces={} truncated={}",
                tenantId, traceId, deviceIdentification, status, traces.size(), truncated);

        return BridgeTracesResultVO.builder()
                .traceId(traceId)
                .deviceIdentification(deviceIdentification)
                .status(status)
                .total(traces.size())
                .truncated(truncated)
                .detailMode(detailMode)
                .traces(traces)
                .build();
    }

    private static BridgeTracesResultVO.Trace toTrace(BridgeTraceMcpResultVO trace) {
        return BridgeTracesResultVO.Trace.builder()
                .traceId(trace.getTraceId())
                .bridgeRuleId(trace.getBridgeRuleId())
                .deviceIdentification(trace.getDeviceIdentification())
                .productIdentification(trace.getProductIdentification())
                .topic(trace.getTopic())
                .statusDesc(trace.getStatusDesc())
                .directionDesc(trace.getDirectionDesc())
                .triggerSourceDesc(trace.getTriggerSourceDesc())
                .actionType(trace.getActionType())
                .stepCount(trace.getStepCount())
                .totalLatencyMs(trace.getTotalLatencyMs())
                .startTime(trace.getStartTime())
                .endTime(trace.getEndTime())
                .errorMsg(trace.getErrorMsg())
                .sourcePayloadSummary(trace.getSourcePayloadSummary())
                .resultSummary(trace.getResultSummary())
                .summaryTruncated(trace.getSummaryTruncated())
                .steps(toSteps(trace))
                .build();
    }

    private static List<BridgeTracesResultVO.Step> toSteps(BridgeTraceMcpResultVO trace) {
        if (trace.getSteps() == null) {
            return null;
        }
        return trace.getSteps().stream()
                .filter(Objects::nonNull)
                .map(step -> BridgeTracesResultVO.Step.builder()
                        .stepNo(step.getStepNo())
                        .stepType(step.getStepType())
                        .stepName(step.getStepName())
                        .statusDesc(step.getStatusDesc())
                        .latencyMs(step.getLatencyMs())
                        .errorMsg(step.getErrorMsg())
                        .startedAt(step.getStartedAt())
                        .build())
                .toList();
    }
}
