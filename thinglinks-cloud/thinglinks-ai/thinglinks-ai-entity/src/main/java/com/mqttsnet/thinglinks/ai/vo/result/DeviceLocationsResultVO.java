package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * 设备地理位置清单。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceLocationsResultVO", description = "设备位置清单")
public class DeviceLocationsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次返回的条数")
    private Integer count;

    @Schema(description = "是否被条数上限截断。为 true 时不能断定「只有这些设备有位置」，请收窄行政区划或分批按设备标识查")
    private Boolean truncated;

    @Schema(description = "查询到的位置。<b>空清单表示这些设备没有录入位置</b>，不代表设备不存在或已离线——"
            + "位置与设备档案分表存放，没录位置是常态，不要据此判断设备状态")
    private List<Location> locations;

    @Schema(description = "请求里给了、但没有位置记录的设备标识。逐台确认「哪些没录」比只看返回条数可靠")
    private List<String> withoutLocation;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "Location", description = "单台设备的位置")
    public static class Location implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "设备标识")
        private String deviceIdentification;

        @Schema(description = "纬度")
        private BigDecimal latitude;

        @Schema(description = "经度")
        private BigDecimal longitude;

        @Schema(description = "详细地址")
        private String fullName;

        @Schema(description = "省级行政区编码")
        private String provinceCode;

        @Schema(description = "地市级行政区编码")
        private String cityCode;

        @Schema(description = "区县级行政区编码")
        private String regionCode;

        @Schema(description = "备注")
        private String remark;
    }
}
