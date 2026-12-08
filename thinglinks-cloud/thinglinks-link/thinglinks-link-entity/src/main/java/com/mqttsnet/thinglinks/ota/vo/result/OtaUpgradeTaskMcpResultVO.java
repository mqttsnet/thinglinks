package com.mqttsnet.thinglinks.ota.vo.result;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * OTA 升级任务 MCP 出参
 * </p>
 * 一个任务一行，附该任务下设备按升级状态的计数。
 *
 * <p><b>与规则执行统计相反，OTA 有明确的失败态</b>：任务状态有「失败」，
 * 设备记录状态有「升级失败」。所以 {@code deviceFailureCount} 就是真的失败台数，
 * 可以直接回答「多少台没升成」，不需要像规则那样绕开。
 *
 * <p>升级包下载地址不在出参里：那是内部文件位置，模型拿到既没用又可能被当成可访问链接复述出去。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OtaUpgradeTaskMcpResultVO", description = "OTA 升级任务 MCP 出参")
public class OtaUpgradeTaskMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "任务ID，查该任务逐设备明细时作为入参")
    private Long taskId;

    @Schema(description = "任务名称")
    private String taskName;

    @Schema(description = "任务状态编码")
    private Integer taskStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_TASK_STATUS)
    @Schema(description = "任务状态，已回显为中文名称")
    private String taskStatusDesc;

    @Schema(description = "升级方式编码")
    private Integer upgradeMethod;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_UPGRADE_METHOD)
    @Schema(description = "升级方式，已回显为中文名称")
    private String upgradeMethodDesc;

    @Schema(description = "升级范围编码")
    private Integer upgradeScope;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_UPGRADE_SCOPE)
    @Schema(description = "升级范围，已回显为中文名称")
    private String upgradeScopeDesc;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "升级包名称")
    private String packageName;

    @Schema(description = "升级包类型编码")
    private Integer packageType;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_PACKAGES_TYPE)
    @Schema(description = "升级包类型，已回显为中文名称")
    private String packageTypeDesc;

    @Schema(description = "目标版本，即这个任务要把设备升到的版本")
    private String targetVersion;

    /**
     * 允许升级的来源版本，逗号分隔。为空表示不限来源版本。
     * 设备当前版本不在这个清单里时不会进入升级范围——「这台为什么没被升」常常就是这个原因。
     */
    @Schema(description = "允许的来源版本清单，逗号分隔；为空表示不限来源版本")
    private String sourceVersions;

    @Schema(description = "计划开始时间")
    private LocalDateTime scheduledStartTime;

    @Schema(description = "计划结束时间")
    private LocalDateTime scheduledEndTime;

    @Schema(description = "已重试次数")
    private Integer currentRetryCount;

    @Schema(description = "最大重试次数")
    private Integer maxRetryCount;

    @Schema(description = "任务下设备总数")
    private Long deviceTotalCount;

    @Schema(description = "待升级设备数")
    private Long devicePendingCount;

    @Schema(description = "升级中设备数")
    private Long deviceUpgradingCount;

    @Schema(description = "升级成功设备数")
    private Long deviceSuccessCount;

    @Schema(description = "升级失败设备数")
    private Long deviceFailureCount;

    @Schema(description = "任务描述")
    private String description;
}
