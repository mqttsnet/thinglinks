package com.mqttsnet.thinglinks.ai.tool.platform.log;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyOperationsResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 操作记录查询。取数走 {@link BaseOperationLogFacade#findSelfHistory}，
 * 底层为 {@code /inner/baseOperationLog/selfHistory}。
 *
 * <p>时间窗与条数的上限由 base 侧收口，这里把模型给的参数原样传下去。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OperationLogTool {

    private final BaseOperationLogFacade baseOperationLogFacade;

    public MyOperationsResultVO currentOperations(Integer days, Integer limit) {
        Long userId = ContextUtil.getUserId();
        ArgumentAssert.notNull(userId, "无法获取当前用户");

        R<BaseOperationLogHistoryMcpResultVO> result = baseOperationLogFacade.findSelfHistory(userId, days, limit);
        // 空清单与「上游不可用」在模型眼里一样，后者会被当成「这段时间什么都没改过」说出去
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("操作日志服务");
        }
        BaseOperationLogHistoryMcpResultVO data = result.getData();
        if (data == null) {
            throw BizException.wrap("操作日志服务未返回数据");
        }

        List<BaseOperationLogMcpResultVO> source = data.getRecords() == null
                ? Collections.emptyList() : data.getRecords();
        List<MyOperationsResultVO.Item> records = source.stream()
                .map(item -> MyOperationsResultVO.Item.builder()
                        .startTime(item.getStartTime())
                        .type(item.getType())
                        .description(item.getDescription())
                        .requestUri(item.getRequestUri())
                        .httpMethod(item.getHttpMethod())
                        .consumingTime(item.getConsumingTime())
                        .requestIp(item.getRequestIp())
                        .build())
                .toList();

        log.info("[ai-mcp] currentOperations userId={} since={} total={} truncated={}",
                userId, data.getSince(), data.getTotal(), data.getTruncated());

        return MyOperationsResultVO.builder()
                .since(data.getSince())
                .total(data.getTotal())
                .truncated(data.getTruncated())
                .records(records)
                .build();
    }
}
