package com.mqttsnet.thinglinks.ai.tool.iot.ota;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.OtaTasksResultVO;
import com.mqttsnet.thinglinks.link.facade.OtaOpenInnerFacade;
import com.mqttsnet.thinglinks.ota.vo.result.OtaUpgradeTaskMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * OTA 升级任务清单。取数走 {@link OtaOpenInnerFacade#listUpgradeTasksByNorthbound}，
 * 底层为 {@code /inner/otaOpen}。
 *
 * <p>按产品筛选在下游要绕一层：升级任务表不带产品标识，产品挂在升级包上，
 * 所以先由产品查出升级包再按包定位任务。该产品没有升级包时直接返回空清单，
 * 而不是退化成「不限产品」把全部任务捞回来。
 *
 * <p>设备计数来自 {@code ota_upgrade_records} 的聚合，一个任务一次查询，
 * 所以下游先截断到 limit 再补计数。计数查不到时留 null 而不是填 0——
 * 「没查到」和「一台都没有」对模型是两个完全不同的结论。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OtaTaskTool {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final OtaOpenInnerFacade otaOpenInnerFacade;

    /**
     * @param productIdentification 产品标识，可空
     * @param taskStatus            任务状态，可空
     * @param limit                 返回条数上限，可空
     */
    public OtaTasksResultVO listUpgradeTasks(String productIdentification, Integer taskStatus, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedLimit = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        R<List<OtaUpgradeTaskMcpResultVO>> result = otaOpenInnerFacade.listUpgradeTasksByNorthbound(
                productIdentification, taskStatus, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("设备服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询OTA升级任务清单失败，请稍后重试"));
        }
        List<OtaUpgradeTaskMcpResultVO> source = Optional.ofNullable(result.getData())
                .orElseGet(Collections::emptyList);
        // 下游多取一条用于判断截断，这里据此设标记并裁回上限
        boolean truncated = source.size() > normalizedLimit;
        List<OtaUpgradeTaskMcpResultVO> kept = truncated ? source.subList(0, normalizedLimit) : source;

        List<OtaTasksResultVO.Task> tasks = kept.stream()
                .filter(Objects::nonNull)
                .map(OtaTaskTool::toTask)
                .toList();

        log.info("[ai-mcp] listUpgradeTasks tenantId={} productIdentification={} taskStatus={} tasks={} truncated={}",
                tenantId, productIdentification, taskStatus, tasks.size(), truncated);

        return OtaTasksResultVO.builder()
                .productIdentification(productIdentification)
                .taskStatus(taskStatus)
                .total(tasks.size())
                .truncated(truncated)
                .tasks(tasks)
                .build();
    }

    private static OtaTasksResultVO.Task toTask(OtaUpgradeTaskMcpResultVO task) {
        return OtaTasksResultVO.Task.builder()
                .taskId(task.getTaskId())
                .taskName(task.getTaskName())
                .taskStatus(task.getTaskStatus())
                .taskStatusDesc(task.getTaskStatusDesc())
                .upgradeMethodDesc(task.getUpgradeMethodDesc())
                .upgradeScopeDesc(task.getUpgradeScopeDesc())
                .productIdentification(task.getProductIdentification())
                .packageName(task.getPackageName())
                .packageTypeDesc(task.getPackageTypeDesc())
                .targetVersion(task.getTargetVersion())
                .sourceVersions(task.getSourceVersions())
                .scheduledStartTime(task.getScheduledStartTime())
                .scheduledEndTime(task.getScheduledEndTime())
                .currentRetryCount(task.getCurrentRetryCount())
                .maxRetryCount(task.getMaxRetryCount())
                .deviceTotalCount(task.getDeviceTotalCount())
                .devicePendingCount(task.getDevicePendingCount())
                .deviceUpgradingCount(task.getDeviceUpgradingCount())
                .deviceSuccessCount(task.getDeviceSuccessCount())
                .deviceFailureCount(task.getDeviceFailureCount())
                .description(task.getDescription())
                .build();
    }
}
