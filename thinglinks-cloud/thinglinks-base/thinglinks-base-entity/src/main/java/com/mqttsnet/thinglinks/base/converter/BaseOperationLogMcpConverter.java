package com.mqttsnet.thinglinks.base.converter;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.mqttsnet.thinglinks.base.entity.system.BaseOperationLog;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogHistoryMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogMcpResultVO;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Description:
 * 操作日志 MCP 出参转换器
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 * {@code BaseOperationLogExt} 的 params / result / exDetail 装的是完整请求参数与返回值，
 * 可能带口令、令牌与他人数据，绝不可返回；{@code classPath} / {@code actionMethod} / {@code ua}
 * 是内部实现细节与长文本，对诊断无增量。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/16
 */
public class BaseOperationLogMcpConverter {

    private BaseOperationLogMcpConverter() {
    }

    public static BaseOperationLogHistoryMcpResultVO toHistory(IPage<BaseOperationLog> page, LocalDateTime since) {
        List<BaseOperationLogMcpResultVO> records = page.getRecords().stream()
                .map(BaseOperationLogMcpConverter::toRecord)
                .toList();

        return BaseOperationLogHistoryMcpResultVO.builder()
                .since(since)
                .total(page.getTotal())
                .truncated(page.getTotal() > records.size())
                .records(records)
                .build();
    }

    /**
     * 枚举取 code 存 String：MCP VO 不实现 {@code EchoVO}，回显走就地替换，枚举字段接不住中文标签
     */
    private static BaseOperationLogMcpResultVO toRecord(BaseOperationLog log) {
        return BaseOperationLogMcpResultVO.builder()
                .type(log.getType() == null ? null : log.getType().getCode())
                .description(log.getDescription())
                .requestUri(log.getRequestUri())
                .httpMethod(log.getHttpMethod() == null ? null : log.getHttpMethod().getCode())
                .startTime(log.getStartTime())
                .consumingTime(log.getConsumingTime())
                .userName(log.getUserName())
                .requestIp(log.getRequestIp())
                .build();
    }

    /**
     * 审计口径：范围是调用者数据范围内的全部人，所以把筛选条件一并回显，
     * 让调用方能确认「这个结果是按什么条件筛出来的」。
     */
    public static BaseOperationLogAuditMcpResultVO toAudit(IPage<BaseOperationLog> page, LocalDateTime since,
                                                          Map<Long, String> operatorNames, boolean operatorMatched,
                                                          String operator, String description, String type) {
        // 操作人是这个工具的答案本身，所以在这里就把 createdBy 翻成姓名：
        // 表上的 user_name 平台没写过值，原样透出去每条都是空的
        List<BaseOperationLogMcpResultVO> records = page.getRecords().stream()
                .map(entity -> toRecord(entity).setUserName(operatorName(operatorNames, entity.getCreatedBy())))
                .toList();

        return BaseOperationLogAuditMcpResultVO.builder()
                .since(since)
                .operator(operator)
                .matchedOperators(operatorNames.values().stream().distinct().sorted().toList())
                .operatorMatched(operatorMatched)
                .description(description)
                .type(type)
                .total(page.getTotal())
                .truncated(page.getTotal() > records.size())
                .records(records)
                .build();
    }

    /**
     * createdBy 为 null 的记录是<b>系统自己发起的操作</b>（例如规则引擎按模板发告警通知），
     * 本来就没有操作人。这里必须先判空再查表：{@code Map.of()} 这类不可变 Map
     * <b>连 get(null) 都会抛 NPE</b>，而不是像 HashMap 那样返回 null——
     * 按人筛没匹配到人时传进来的正好是 Map.of()，直接查就会整个请求 500。
     */
    private static String operatorName(Map<Long, String> operatorNames, Long createdBy) {
        return createdBy == null ? null : operatorNames.get(createdBy);
    }
}
