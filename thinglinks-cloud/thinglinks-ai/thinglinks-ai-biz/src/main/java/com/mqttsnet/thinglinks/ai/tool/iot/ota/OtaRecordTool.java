package com.mqttsnet.thinglinks.ai.tool.iot.ota;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.OtaRecordsResultVO;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * OTA 逐设备升级记录。取数走 {@link OtaOpenInnerFacade#listUpgradeRecordsByNorthbound}，
 * 底层为 {@code /inner/otaOpen}。
 *
 * <p>任务ID与设备标识<b>至少要给一个</b>：两个都不给就退化成「把这个租户所有升级记录捞一遍」，
 * 既读不完也没有诊断意义。校验放在工具与下游两处，任一条路径单独被调用时都拦得住。
 *
 * <p><b>刻意不提供时间区间入参。</b>下游 {@code OtaUpgradeRecordsPageQuery} 的
 * startTime/endTime 在 wrapper 里拼的是 {@code start_time <= ?} 与 {@code end_time >= ?}，
 * 筛的是「跨越该窗口」的记录而不是「落在窗口内」的。把这样一对参数暴露给模型，
 * 它会按字面意思理解成时间范围，然后得到一个看不出错的错误结果。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OtaRecordTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 200;

    private final OtaOpenInnerFacade otaOpenInnerFacade;

    /**
     * @param taskId               任务ID，与 deviceIdentification 至少给一个
     * @param deviceIdentification 设备标识，与 taskId 至少给一个
     * @param upgradeStatus        升级状态，可空
     * @param limit                返回条数上限，可空
     */
    public OtaRecordsResultVO listUpgradeRecords(Long taskId, String deviceIdentification,
                                                 Integer upgradeStatus, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.isFalse(taskId == null && StrUtil.isBlank(deviceIdentification),
                "任务ID与设备标识至少要给一个：只给任务ID看这个任务里各设备升得怎么样，"
                        + "只给设备标识看这台设备被升过几次");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<OtaUpgradeRecordMcpResultVO>> result = otaOpenInnerFacade.listUpgradeRecordsByNorthbound(
                taskId, deviceIdentification, upgradeStatus, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询OTA升级记录失败，请稍后重试"));
        }
        List<OtaUpgradeRecordMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<OtaUpgradeRecordMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<OtaRecordsResultVO.Record> records = kept.stream()
                .filter(Objects::nonNull)
                .map(OtaRecordTool::toRecord)
                .toList();

        log.info("[ai-mcp] listUpgradeRecords tenantId={} taskId={} deviceIdentification={} upgradeStatus={} records={} truncated={}",
                tenantId, taskId, deviceIdentification, upgradeStatus, records.size(), truncated);

        return OtaRecordsResultVO.builder()
                .taskId(taskId)
                .deviceIdentification(deviceIdentification)
                .upgradeStatus(upgradeStatus)
                .total(records.size())
                .truncated(truncated)
                .records(records)
                .build();
    }

    private static OtaRecordsResultVO.Record toRecord(OtaUpgradeRecordMcpResultVO record) {
        return OtaRecordsResultVO.Record.builder()
                .taskId(record.getTaskId())
                .deviceIdentification(record.getDeviceIdentification())
                .upgradeStatus(record.getUpgradeStatus())
                .upgradeStatusDesc(record.getUpgradeStatusDesc())
                .sourceVersion(record.getSourceVersion())
                .targetVersion(record.getTargetVersion())
                .progress(record.getProgress())
                .errorCode(record.getErrorCode())
                .errorMessage(record.getErrorMessage())
                .commandSendStatusDesc(record.getCommandSendStatusDesc())
                .lastCommandSendTime(record.getLastCommandSendTime())
                .appConfirmationStatusDesc(record.getAppConfirmationStatusDesc())
                .startTime(record.getStartTime())
                .endTime(record.getEndTime())
                .build();
    }
}
