package com.mqttsnet.thinglinks.ai.tool.platform.log;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.OperationAuditResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 操作审计。取数走 {@link BaseOperationLogFacade#findAuditHistory}，
 * 底层为 {@code /inner/baseOperationLog}。
 *
 * <p>回答「这个配置是谁改的」——事故复盘的第一问。与 {@code get_my_recent_operations}
 * 是一对：那条答「我改过什么」，这条答「谁改过什么」。
 *
 * <p><b>只有操作元信息，答不了「改成了什么值」。</b>完整请求参数与返回值在
 * {@code base_operation_log_ext} 里，可能带口令、令牌与他人数据，整条链路都不取。
 * 这是刻意的取舍，不是漏了。
 *
 * <p><b>按人筛不是按 user_name 列筛</b>：那个字段建表时就有、平台却从来没写过值，
 * 直接按它模糊匹配语法完全成立、永远返回 0 条，会把「查无此人」说成「这个人什么都没做」。
 * 服务端改成先按 {@code base_employee.real_name}（同库、未加密）把姓名翻成 userId，
 * 再按 {@code created_by} 过滤，所以按人筛是真的生效的。
 * 记录上的操作人姓名也由 {@code created_by} 翻译而来。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OperationAuditTool {

    private final BaseOperationLogFacade baseOperationLogFacade;

    /**
     * @param operator    操作人姓名关键字，可空
     * @param description 操作描述关键字，可空
     * @param type        日志类型（OPT/EX），可空
     * @param days        回溯天数，可空
     * @param limit       返回条数上限，可空
     */
    public OperationAuditResultVO findAudit(String operator, String description, String type,
                                            Integer days, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        R<BaseOperationLogAuditMcpResultVO> result =
                baseOperationLogFacade.findAuditHistory(operator, description, type, days, limit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("日志服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询操作审计失败，请稍后重试"));
        }
        BaseOperationLogAuditMcpResultVO source = result.getData();
        if (source == null) {
            throw BizException.wrap("查询操作审计失败，请稍后重试");
        }

        List<OperationAuditResultVO.Record> records =
                Optional.ofNullable(source.getRecords()).orElseGet(Collections::emptyList).stream()
                        .filter(Objects::nonNull)
                        .map(OperationAuditTool::toRecord)
                        .toList();

        log.info("[ai-mcp] findAudit tenantId={} operator={} description={} type={} matched={} total={} records={}",
                tenantId, operator, description, type, source.getOperatorMatched(),
                source.getTotal(), records.size());

        return OperationAuditResultVO.builder()
                .since(source.getSince())
                .operator(source.getOperator())
                .matchedOperators(Optional.ofNullable(source.getMatchedOperators())
                        .orElseGet(Collections::emptyList))
                .operatorMatched(source.getOperatorMatched())
                .description(source.getDescription())
                .type(source.getType())
                .total(source.getTotal())
                .truncated(source.getTruncated())
                .records(records)
                .build();
    }

    private static OperationAuditResultVO.Record toRecord(BaseOperationLogMcpResultVO log) {
        return OperationAuditResultVO.Record.builder()
                .userName(log.getUserName())
                .description(log.getDescription())
                .type(log.getType())
                .requestUri(log.getRequestUri())
                .httpMethod(log.getHttpMethod())
                .startTime(log.getStartTime())
                .consumingTime(log.getConsumingTime())
                .requestIp(log.getRequestIp())
                .build();
    }
}
