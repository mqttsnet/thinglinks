package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.ota.dto.OtaUpgradeTasksResultDTO;
import com.mqttsnet.thinglinks.ota.dto.OtaUpgradesResultDTO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeRecordsSummaryResultVO;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeTaskMcpResultVO;

import java.util.Optional;

/**
 * Description:
 * OTA 升级任务 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>升级包的 {@code fileLocation} 刻意不带出来——那是内部存储位置，
 * 对诊断没有帮助，却可能被模型当成可下载链接复述给用户。
 *
 * <p>设备计数由调用方查好后传入：计数来自 {@code ota_upgrade_records} 的聚合，
 * 而任务本身在 {@code ota_upgrade_tasks}，两张表。计数缺失时留 null 而不是填 0，
 * 「没查到计数」和「一台都没有」必须能区分开。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class OtaUpgradeTaskMcpConverter {

    private OtaUpgradeTaskMcpConverter() {
    }

    /**
     * @param task    任务及其关联的升级包
     * @param summary 该任务下设备按升级状态的计数，允许为 null
     */
    public static OtaUpgradeTaskMcpResultVO toMcp(OtaUpgradeTasksResultDTO task,
                                                  OtaUpgradeRecordsSummaryResultVO summary) {
        if (task == null) {
            return null;
        }
        OtaUpgradesResultDTO pkg = task.getOtaUpgradesResult();
        return OtaUpgradeTaskMcpResultVO.builder()
                .taskId(task.getId())
                .taskName(task.getTaskName())
                .taskStatus(task.getTaskStatus())
                .taskStatusDesc(code(task.getTaskStatus()))
                .upgradeMethod(task.getUpgradeMethod())
                .upgradeMethodDesc(code(task.getUpgradeMethod()))
                .upgradeScope(task.getUpgradeScope())
                .upgradeScopeDesc(code(task.getUpgradeScope()))
                .productIdentification(pkg == null ? null : pkg.getProductIdentification())
                .packageName(pkg == null ? null : pkg.getPackageName())
                .packageType(pkg == null ? null : pkg.getPackageType())
                .packageTypeDesc(pkg == null ? null : code(pkg.getPackageType()))
                .targetVersion(pkg == null ? null : pkg.getVersion())
                .sourceVersions(task.getSourceVersions())
                .scheduledStartTime(task.getScheduledStartTime())
                .scheduledEndTime(task.getScheduledEndTime())
                .currentRetryCount(task.getCurrentRetryCount())
                .maxRetryCount(task.getMaxRetryCount())
                .deviceTotalCount(count(summary, OtaUpgradeRecordsSummaryResultVO::getTotalCount))
                .devicePendingCount(count(summary, OtaUpgradeRecordsSummaryResultVO::getPendingUpgradeCount))
                .deviceUpgradingCount(count(summary, OtaUpgradeRecordsSummaryResultVO::getUpgradingCount))
                .deviceSuccessCount(count(summary, OtaUpgradeRecordsSummaryResultVO::getUpgradeSuccessCount))
                .deviceFailureCount(count(summary, OtaUpgradeRecordsSummaryResultVO::getUpgradeFailureCount))
                .description(task.getDescription())
                .build();
    }

    private static Long count(OtaUpgradeRecordsSummaryResultVO summary,
                              java.util.function.Function<OtaUpgradeRecordsSummaryResultVO, Long> getter) {
        return Optional.ofNullable(summary).map(getter).orElse(null);
    }

    /** {@code *Desc} 字段回显前装编码字符串，由 {@code @Echo} 就地替换成字典名称 */
    private static String code(Integer value) {
        return value == null ? null : String.valueOf(value);
    }
}
