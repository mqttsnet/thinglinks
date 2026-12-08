package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.AlarmRecordsResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 告警记录查询。取数走 {@link RuleMcpFacade#listAlarmRecords}，
 * 底层为 {@code /inner/mcp/rule}。
 *
 * <p><b>这个工具答不了「哪台设备触发的」，而且必须让模型知道它答不了。</b>
 * 平台的 {@code rule_alarm_record} 表里没有设备字段，也没有指回规则条件的外键；
 * 设备信息只可能出现在告警文案里——那是用户自定义模板渲染出来的 Markdown，
 * 写没写 {@code ${device.identification}} 全看模板作者。
 *
 * <p>所以这里做了两件事：一是<b>不解析文案</b>（从「设备：某某（12345）」的措辞里抠标识符，
 * 依赖当前模板的用词和标点，改一次模板就静默失效，且失效方式是解析出一个错的设备）；
 * 二是显式返回 {@code deviceIdentityStructured=false}。不返回这个标记的话，
 * 模型看到记录里没有设备，最可能的反应就是自己从文案里认一个，然后当成平台查证过的事实讲出去。
 *
 * <p>与 {@code list_rule_conditions} 的接力：记录里的 {@code alarmIdentification}
 * 可以直接拿去查这条规则的阈值，「为什么一直报警」要两个工具一起才答得完整。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlarmRecordTool {

    private static final int DEFAULT_DAYS = 7;
    private static final int MAX_DAYS = 90;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final RuleMcpFacade ruleMcpFacade;

    /**
     * @param alarmIdentification 告警规则标识，可空
     * @param handledStatus       处理状态（0 待处理 / 1 处理中 / 2 已解决），可空
     * @param days                回溯天数，可空
     * @param limit               返回条数上限，可空
     */
    public AlarmRecordsResultVO getAlarmRecords(String alarmIdentification, Integer handledStatus,
                                                Integer days, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedDays = days == null || days <= 0 ? DEFAULT_DAYS : Math.min(days, MAX_DAYS);
        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<RuleAlarmRecordMcpResultVO>> result = ruleMcpFacade.listAlarmRecords(
                alarmIdentification, handledStatus, normalizedDays, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("规则服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询告警记录失败，请稍后重试"));
        }
        List<RuleAlarmRecordMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<RuleAlarmRecordMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<AlarmRecordsResultVO.Record> records = kept.stream()
                .filter(Objects::nonNull)
                .map(AlarmRecordTool::toRecord)
                .toList();

        log.info("[ai-mcp] getAlarmRecords tenantId={} alarmIdentification={} handledStatus={} days={} records={}",
                tenantId, alarmIdentification, handledStatus, normalizedDays, records.size());

        return AlarmRecordsResultVO.builder()
                .since(LocalDateTime.now().minusDays(normalizedDays))
                .alarmIdentification(alarmIdentification)
                .total(records.size())
                .truncated(truncated)
                // 恒 false，且必须显式给：见类注释
                .deviceIdentityStructured(false)
                .records(records)
                .build();
    }

    private static AlarmRecordsResultVO.Record toRecord(RuleAlarmRecordMcpResultVO source) {
        return AlarmRecordsResultVO.Record.builder()
                .occurredTime(source.getOccurredTime())
                .alarmIdentification(source.getAlarmIdentification())
                .alarmName(source.getAlarmName())
                .alarmScene(source.getAlarmScene())
                .alarmLevel(source.getAlarmLevel())
                .handledStatusDesc(source.getHandledStatusDesc())
                .handledTime(source.getHandledTime())
                .handlingNotes(source.getHandlingNotes())
                .resolvedTime(source.getResolvedTime())
                .resolutionNotes(source.getResolutionNotes())
                .contentMarkdown(source.getContentData())
                .build();
    }
}
