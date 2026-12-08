package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 产品版本分布
 * </p>
 * 各产品版本上各绑了多少台设备，并带该版本的发布状态。
 *
 * <p>典型用途是发布或升级之后的收尾核对：<b>还有多少台没切过来</b>。
 * 与 OTA 的三个工具配合——OTA 告诉你任务成功多少台，这里告诉你设备实际停在哪个版本。
 *
 * <p>两个数不能混：
 * <ul>
 * <li>{@code unboundDeviceCount} 是<b>没绑任何版本</b>的设备，不是「绑在旧版本上」。
 * 这类设备不受物模型版本约束，要处理的事情不同。</li>
 * <li>{@code versionExists} 为 false 表示设备绑在一个<b>已经被清理掉的版本</b>上，
 * 物模型来源已不存在，属于要单独处理的异常，不能当普通版本汇报。</li>
 * </ul>
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ProductVersionDistributionResultVO", description = "产品版本分布")
public class ProductVersionDistributionResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "产品名称")
    private String productName;

    @Schema(description = "该产品的设备总数")
    private Long totalDevices;

    @Schema(description = "未绑定任何产品版本的设备数；与「绑在旧版本上」不是一回事")
    private Long unboundDeviceCount;

    @Schema(description = "各版本的设备分布，按设备数从多到少")
    private List<VersionBucket> versions;

    /**
     * 一个版本上的设备分布
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "ProductVersionDistributionResultVO.VersionBucket", description = "版本分布")
    public static class VersionBucket implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "产品版本号，即设备详情里的 boundProductVersionNo")
        private String versionNo;

        @Schema(description = "绑定在该版本上的设备数")
        private Long deviceCount;

        @Schema(description = "版本状态名称：草稿/已发布/灰度中/影子/已回滚/已归档")
        private String versionStatusDesc;

        @Schema(description = "发布方式名称：全量/灰度/影子")
        private String publishStrategyDesc;

        @Schema(description = "发布时间；未发布的版本为空")
        private LocalDateTime publishTime;

        @Schema(description = "版本表里是否还存在该版本；false 表示设备绑在已被清理的版本上，需要单独处理")
        private Boolean versionExists;
    }
}
