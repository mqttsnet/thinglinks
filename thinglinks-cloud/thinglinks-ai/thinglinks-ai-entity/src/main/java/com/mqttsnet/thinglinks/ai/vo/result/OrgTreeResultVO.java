package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * 组织架构
 * </p>
 * 扁平返回并带 {@code parentId} 与 {@code treeGrade}，需要层级时由使用方自己拼。
 *
 * <p>这个工具是<b>「按组织选人」的入口</b>：拿到 orgId 后接 {@code list_employees} 的 orgId 入参。
 * 与设备侧 {@code list_device_groups} → {@code list_devices} 的关系完全对应。
 *
 * <p>组织名<b>可以搜</b>（未加密），这一点与设备名、分组名、用户名都不同。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OrgTreeResultVO", description = "组织架构")
public class OrgTreeResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的组织类型，未按类型筛时为空")
    private String type;

    @Schema(description = "本次筛选的名称关键字，未按名称筛时为空")
    private String name;

    @Schema(description = "返回的组织数")
    private Integer total;

    @Schema(description = "是否还有更多组织未返回；为 true 时不能据此回答组织总数")
    private Boolean truncated;

    @Schema(description = "组织清单")
    private List<Org> orgs;

    /**
     * 一个组织
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "OrgTreeResultVO.Org", description = "组织")
    public static class Org implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "组织ID，作为 list_employees 的 orgId 入参可筛出这个组织的人")
        private Long orgId;

        @Schema(description = "组织名称")
        private String name;

        @Schema(description = "简称")
        private String shortName;

        @Schema(description = "组织类型名称：单位 / 部门")
        private String typeDesc;

        @Schema(description = "父组织ID；为空或 0 表示顶层")
        private Long parentId;

        @Schema(description = "层级，从 1 开始")
        private Integer treeGrade;

        @Schema(description = "是否启用")
        private Boolean state;

        @Schema(description = "组织下的员工数；0 表示这个组织没有人，按它筛人会得到空结果")
        private Long employeeCount;
    }
}
