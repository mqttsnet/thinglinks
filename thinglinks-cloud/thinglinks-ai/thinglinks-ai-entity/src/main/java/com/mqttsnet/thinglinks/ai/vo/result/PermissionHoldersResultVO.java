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
 * 权限持有者
 * </p>
 * 回答「谁能做某件事」。与 {@code get_my_permissions}（我能做什么）是一对，
 * 而权限治理的日常问法是这一条。
 *
 * <p>权限查询按企业当前有效的资源授权匹配。返回调用者可见的显式获权员工及管理员。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "PermissionHoldersResultVO", description = "权限持有者")
public class PermissionHoldersResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "查询的权限码")
    private String permissionCode;

    @Schema(description = "该权限码是否属于本企业当前有效的资源授权")
    private Boolean permissionExists;

    @Schema(description = "被显式授予该权限的人数")
    private Integer grantedCount;

    @Schema(description = "租户管理员人数")
    private Integer adminCount;

    @Schema(description = "被显式授予该权限的员工")
    private List<Holder> grantedEmployees;

    @Schema(description = "企业已开通该权限时拥有访问权的可见管理员")
    private List<Holder> adminEmployees;

    @Schema(description = "命中该权限的角色数")
    private Integer matchedRoleCount;

    /**
     * 一个持有者
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "PermissionHoldersResultVO.Holder", description = "权限持有者")
    public static class Holder implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "员工ID，可作为 list_employees 等工具的参照")
        private Long employeeId;

        @Schema(description = "实名")
        private String realName;

        @Schema(description = "职位状态编码：10-在职 20-离职。离职的人仍持有权限是需要指出的风险")
        private String positionStatus;

        @Schema(description = "职位状态，已回显为当前租户的中文名称。判断「离职的人还留着权限」看这个，不要照编码猜")
        private String positionStatusDesc;
    }
}
