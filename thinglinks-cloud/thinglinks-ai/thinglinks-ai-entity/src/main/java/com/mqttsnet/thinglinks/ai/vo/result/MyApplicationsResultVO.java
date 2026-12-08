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
 * 当前企业已开通的应用
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyApplicationsResultVO", description = "已开通的应用")
public class MyApplicationsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "应用总数")
    private Integer total;

    @Schema(description = "清单是否被截断")
    private Boolean truncated;

    @Schema(description = "应用清单")
    private List<Item> applications;

    /**
     * 单个应用
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MyApplicationsResultVO.Item", description = "应用")
    public static class Item implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "应用ID")
        private Long applicationId;

        @Schema(description = "应用名称")
        private String name;

        @Schema(description = "版本")
        private String version;

        @Schema(description = "类型，已回显为中文名称")
        private String type;

        @Schema(description = "简介")
        private String introduce;

        @Schema(description = "是否内置通用应用")
        private Boolean isGeneral;

        /**
         * 应用级到期时间，可能先于企业到期
         */
        @Schema(description = "应用到期时间，为空表示不过期")
        private LocalDateTime expirationTime;

        @Schema(description = "是否已过期")
        private Boolean expired;

        @Schema(description = "状态")
        private String state;
    }
}
