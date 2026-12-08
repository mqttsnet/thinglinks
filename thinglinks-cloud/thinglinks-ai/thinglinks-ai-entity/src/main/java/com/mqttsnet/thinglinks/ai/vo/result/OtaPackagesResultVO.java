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
 * OTA 升级包清单
 * </p>
 * 回答「这个产品能升到哪些版本」。
 *
 * <p><b>不含升级包下载地址</b>：那是内部存储位置，对诊断没有帮助，
 * 拿出来只会被当成可访问链接复述给用户。
 *
 * <p>回答「能升到哪个版本」必须连 {@code statusDesc} 一起看：
 * 非启用状态的包即便版本号更高也升不上去，只报版本号会给出做不到的建议。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OtaPackagesResultVO", description = "OTA 升级包清单")
public class OtaPackagesResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的产品标识，未按产品筛时为空")
    private String productIdentification;

    @Schema(description = "本次筛选的升级包类型，未按类型筛时为空")
    private Integer packageType;

    @Schema(description = "返回的升级包数")
    private Integer total;

    @Schema(description = "是否还有更多升级包未返回；为 true 时不能据此回答升级包总数")
    private Boolean truncated;

    @Schema(description = "升级包清单")
    private List<Package> packages;

    /**
     * 一个升级包
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "OtaPackagesResultVO.Package", description = "升级包")
    public static class Package implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "升级包ID")
        private Long packageId;

        @Schema(description = "升级包名称")
        private String packageName;

        @Schema(description = "升级包类型名称，区分软件包与固件包")
        private String packageTypeDesc;

        @Schema(description = "所属产品标识")
        private String productIdentification;

        @Schema(description = "版本号")
        private String version;

        @Schema(description = "对应的产品版本号")
        private String productVersionNo;

        @Schema(description = "升级包状态编码")
        private Integer status;

        @Schema(description = "升级包状态名称；非启用状态的包升不上去")
        private String statusDesc;

        @Schema(description = "升级包描述")
        private String description;

        @Schema(description = "创建时间")
        private LocalDateTime createdTime;
    }
}
