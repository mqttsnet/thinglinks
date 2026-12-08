package com.mqttsnet.thinglinks.productversion.vo.result;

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
import java.util.List;

/**
 * <p>
 * 产品版本分布 MCP 出参
 * </p>
 * 一个产品版本一行，带设备数与该版本的发布状态。回答「这个产品的设备都在什么版本」
 * 「发布之后还有多少台没切过来」。
 *
 * <p>{@code versionNo} 就是设备上的 {@code boundProductVersionNo}，平台里没有更短的别名——
 * 软固件那种 {@code 1.0.0} 形式的版本号属于 OTA 升级包，与产品版本不是一回事。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "ProductVersionDistributionMcpResultVO", description = "产品版本分布 MCP 出参")
public class ProductVersionDistributionMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "产品名称")
    private String productName;

    @Schema(description = "该产品的设备总数")
    private Long totalDevices;

    /**
     * 没有绑定任何产品版本的设备数。这类设备不受物模型版本约束，
     * 单独列出来而不是混进某个版本里——「未绑定」和「绑在旧版本上」要处理的事情不同
     */
    @Schema(description = "未绑定任何产品版本的设备数")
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
    @Schema(title = "ProductVersionDistributionMcpResultVO.VersionBucket", description = "版本分布")
    public static class VersionBucket implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "产品版本号，即设备上的 boundProductVersionNo")
        private String versionNo;

        @Schema(description = "绑定在该版本上的设备数")
        private Long deviceCount;

        @Schema(description = "版本状态编码")
        private Integer versionStatus;

        @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.PRODUCT_VERSION_STATUS)
        @Schema(description = "版本状态，已回显为中文名称")
        private String versionStatusDesc;

        @Schema(description = "发布方式编码")
        private Integer publishStrategy;

        @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.PRODUCT_PUBLISH_STRATEGY)
        @Schema(description = "发布方式，已回显为中文名称")
        private String publishStrategyDesc;

        @Schema(description = "发布时间；未发布的版本为空")
        private LocalDateTime publishTime;

        /**
         * 版本表里还能不能查到这个版本。为 false 表示有设备绑在一个已被清理掉的版本上——
         * 这类设备的物模型来源已经不存在，是需要单独处理的异常，不能当成普通版本汇报
         */
        @Schema(description = "版本表里是否还存在该版本；false 表示设备绑在已被清理的版本上")
        private Boolean versionExists;
    }
}
