package com.mqttsnet.thinglinks.support.bridge;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.BridgeTraceMcpConverter;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionTraceService;
import com.mqttsnet.thinglinks.vo.query.bridge.BridgeExecutionTracePageQuery;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;

/**
 * 数据桥接追踪的北向查询逻辑。
 *
 * <p><b>放在 biz 层是为了让两条部署路径真正共用同一份实现</b>：
 * {@code RuleOpenInnerController}（cloud 路径）与 {@code RuleOpenInnerFacadeImpl}（boot 路径）
 * 的 classpath 不重叠，本仓其他北向接口因此各写了一遍，靠注释提醒「行为不能漂」。
 * 两个模块都依赖 rule-biz，所以这里能真正收口，不必依赖人去同步。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public final class BridgeTraceQuerySupport {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private BridgeTraceQuerySupport() {
    }

    /**
     * 给了 {@code traceId} 就返回那一次执行的逐步骤明细，否则按条件返回倒序清单。
     *
     * @param traceId              追踪ID，可空
     * @param deviceIdentification 设备标识，可空
     * @param status               整体状态码，可空
     * @param startTime            起始时间 {@code yyyy-MM-dd HH:mm:ss}，可空
     * @param endTime              结束时间 {@code yyyy-MM-dd HH:mm:ss}，可空
     * @param limit                返回条数上限，可空
     */
    public static List<BridgeTraceMcpResultVO> query(BridgeExecutionTraceService service,
                                                     String traceId, String deviceIdentification, String status,
                                                     String startTime, String endTime, Integer limit) {
        if (StrUtil.isNotBlank(traceId)) {
            // 单条模式：带步骤明细，「卡在哪一步」只有逐步骤才答得了
            BridgeExecutionTraceResultVO detail = service.getTraceDetail(traceId);
            if (detail == null) {
                throw BizException.wrap("未找到追踪记录 " + traceId
                        + "，请确认追踪ID是否正确，或该记录已被清理");
            }
            return List.of(BridgeTraceMcpConverter.toMcp(detail, true));
        }

        LocalDateTime from = parseTime(startTime, "起始时间");
        LocalDateTime to = parseTime(endTime, "结束时间");
        if (from != null && to != null) {
            ArgumentAssert.isTrue(to.isAfter(from), "结束时间必须晚于起始时间");
        }
        int safeLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        BridgeExecutionTracePageQuery query = new BridgeExecutionTracePageQuery();
        query.setDeviceIdentification(deviceIdentification);
        query.setStatus(status);
        query.setStartTimeBegin(from);
        query.setStartTimeEnd(to);

        // 多取一条：让调用方能判断还有更多，而不是把取满上限当成「刚好这么多」。
        // 条数上限必须传给下游让它拼进 SQL——在这里 stream().limit() 只是把结果切小，
        // 数据库照旧全表扫描加排序，数据量大时会直接读超时
        return service.getTraceResultVOList(query, safeLimit + 1).stream()
                .filter(Objects::nonNull)
                // 列表模式不带步骤：一次执行会展开成若干步，每条都带会把调用方的上下文占满
                .map(trace -> BridgeTraceMcpConverter.toMcp(trace, false))
                .toList();
    }

    /**
     * 时间格式不合法时<b>直接报错而不是当成没传</b>。
     *
     * <p>当成没传的后果是查询范围从「这一小时」悄悄扩大到「全部」，
     * 返回的数据看起来完全正常，只是回答的不是被问的那个问题。
     */
    private static LocalDateTime parseTime(String text, String label) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim(), TIME_FORMAT);
        } catch (DateTimeParseException e) {
            throw BizException.wrap(label + "格式不正确，应为 yyyy-MM-dd HH:mm:ss，当前值: " + text);
        }
    }
}
